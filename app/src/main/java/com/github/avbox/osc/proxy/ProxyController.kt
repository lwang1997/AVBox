package com.github.avbox.osc.proxy

import android.content.Context
import android.net.Uri
import android.os.Environment
import com.github.avbox.osc.util.AppLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.coroutines.cancellation.CancellationException

/**
 * 代理总控：配置生成、进程启停、节点/分组、订阅导入。
 * UI 只读这里的 StateFlow；所有写操作都走本对象的方法。
 */
object ProxyController {

    const val CORE_VERSION: String = "1.19.34"

    /** 单个 provider 拉取上限：卡住的 provider 不该拖住整个内核启动。 */
    private const val PROVIDER_ITEM_TIMEOUT_MS = 15_000L

    /** 整批 provider 的总预算，超出就用已拿到的那些先启动。 */
    private const val PROVIDER_BATCH_TIMEOUT_MS = 45_000L

    /** 全量测速的并发度：外部控制器是本机 HTTP，瓶颈在各节点的真实往返。 */
    private const val BATCH_DELAY_PARALLELISM = 8

    /** 全量测速单节点单探测点超时；两个探测点回退，最坏 2× 这个值。 */
    private const val BATCH_DELAY_TIMEOUT_MS = 3_000

    /** 订阅自动更新的检查周期：够勤快又不至于频繁拉网络。 */
    private const val AUTO_UPDATE_TICK_MS = 10 * 60_000L

    /** 自动更新间隔上限（一周），越界值一律夹住。 */
    private const val MAX_AUTO_UPDATE_HOURS = 24 * 7

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    @Volatile
    private var store: ProxyStore? = null

    @Volatile
    private var engine: ProxyEngine? = null

    @Volatile
    private var initialized = false

    @Volatile
    private var generation = 0

    @Volatile
    private var restartAttempts = 0

    private var startJob: Job? = null

    /** 订阅定时更新的常驻循环；间隔改成 0 时取消。 */
    private var autoUpdateJob: Job? = null

    private var api: EngineApi? = null

    /** 上一次成功启动用的端口/密钥。重启时优先复用，端口不变就不用重设 WebView 和 Python 环境。 */
    @Volatile
    private var lastMixedPort = 0

    @Volatile
    private var lastControllerPort = 0

    @Volatile
    private var coreSecret: String? = null

    private val _state = MutableStateFlow<ProxyState>(ProxyState.Disabled)
    val state: StateFlow<ProxyState> = _state.asStateFlow()

    private val _settings = MutableStateFlow(ProxySettings())
    val settings: StateFlow<ProxySettings> = _settings.asStateFlow()

    private val _profiles = MutableStateFlow<List<ProxyProfile>>(emptyList())
    val profiles: StateFlow<List<ProxyProfile>> = _profiles.asStateFlow()

    private val _groups = MutableStateFlow<List<ProxyGroup>>(emptyList())
    val groups: StateFlow<List<ProxyGroup>> = _groups.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    @Synchronized
    fun init(context: Context) {
        if (initialized) return
        val appContext = context.applicationContext
        val created = ProxyStore(appContext)
        created.ensureDirs()
        store = created
        val loaded = created.load()
        val profiles = loaded.profiles.filter { created.profileFile(it).isFile }
        _profiles.value = profiles
        val active = profiles.firstOrNull { it.id == loaded.settings.activeProfileId }
        _settings.value = loaded.settings.copy(
            directDomains = loaded.settings.directDomains.orEmpty(),
            directIps = loaded.settings.directIps.orEmpty(),
            proxyDomains = loaded.settings.proxyDomains.orEmpty(),
            proxyIps = loaded.settings.proxyIps.orEmpty(),
        )
        engine = ProxyEngine(appContext, created, scope) { onEngineExit() }
        initialized = true

        if (loaded.settings.enabled && active != null) {
            startInternal()
        } else if (loaded.settings.enabled) {
            // 基于上面已 orEmpty 清洗过的 state 改，不能用 loaded.settings 直接覆盖
            //（Gson 对缺字段会给非空 Kotlin 属性塞 null）。
            _settings.value = _settings.value.copy(enabled = false)
            persist()
            _state.value = ProxyState.Disabled
        }
        startAutoUpdateLoop()
    }

    fun addStateListener(listener: () -> Unit) {
        if (!listeners.contains(listener)) listeners.add(listener)
    }

    fun setEnabled(enabled: Boolean) {
        if (!initialized) return
        if (_settings.value.enabled == enabled) return
        _settings.value = _settings.value.copy(enabled = enabled)
        persist()
        if (enabled) startInternal() else stopInternal()
    }

    fun retry() {
        if (!initialized) return
        if (!_settings.value.enabled) {
            setEnabled(true)
            return
        }
        stopInternal()
        startInternal()
    }

    fun addDirectDomain(input: String): Boolean {
        val domain = MihomoConfigBuilder.normalizeDomain(input) ?: return false
        if (_settings.value.directDomains.orEmpty().any { it.equals(domain, true) }) return true
        _settings.value = _settings.value.copy(
            directDomains = _settings.value.directDomains.orEmpty() + domain,
        )
        persist()
        applyConfigChange()
        return true
    }

    fun removeDirectDomain(domain: String) {
        val next = _settings.value.directDomains.orEmpty().filterNot { it.equals(domain, true) }
        if (next.size == _settings.value.directDomains.orEmpty().size) return
        _settings.value = _settings.value.copy(directDomains = next)
        persist()
        applyConfigChange()
    }

    fun addDirectIp(input: String): Boolean {
        val ip = MihomoConfigBuilder.normalizeIp(input) ?: return false
        if (_settings.value.directIps.orEmpty().any { it.equals(ip, true) }) return true
        _settings.value = _settings.value.copy(
            directIps = _settings.value.directIps.orEmpty() + ip,
        )
        persist()
        applyConfigChange()
        return true
    }

    fun removeDirectIp(ip: String) {
        val next = _settings.value.directIps.orEmpty().filterNot { it.equals(ip, true) }
        if (next.size == _settings.value.directIps.orEmpty().size) return
        _settings.value = _settings.value.copy(directIps = next)
        persist()
        applyConfigChange()
    }

    fun addProxyDomain(input: String): Boolean {
        val domain = MihomoConfigBuilder.normalizeDomain(input) ?: return false
        if (_settings.value.proxyDomains.orEmpty().any { it.equals(domain, true) }) return true
        _settings.value = _settings.value.copy(
            proxyDomains = _settings.value.proxyDomains.orEmpty() + domain,
        )
        persist()
        applyConfigChange()
        return true
    }

    fun removeProxyDomain(domain: String) {
        val next = _settings.value.proxyDomains.orEmpty().filterNot { it.equals(domain, true) }
        if (next.size == _settings.value.proxyDomains.orEmpty().size) return
        _settings.value = _settings.value.copy(proxyDomains = next)
        persist()
        applyConfigChange()
    }

    fun addProxyIp(input: String): Boolean {
        val ip = MihomoConfigBuilder.normalizeIp(input) ?: return false
        if (_settings.value.proxyIps.orEmpty().any { it.equals(ip, true) }) return true
        _settings.value = _settings.value.copy(
            proxyIps = _settings.value.proxyIps.orEmpty() + ip,
        )
        persist()
        applyConfigChange()
        return true
    }

    fun removeProxyIp(ip: String) {
        val next = _settings.value.proxyIps.orEmpty().filterNot { it.equals(ip, true) }
        if (next.size == _settings.value.proxyIps.orEmpty().size) return
        _settings.value = _settings.value.copy(proxyIps = next)
        persist()
        applyConfigChange()
    }

    fun setAutoUpdateHours(hours: Int) {
        val value = hours.coerceIn(0, MAX_AUTO_UPDATE_HOURS)
        if (_settings.value.autoUpdateHours == value) return
        _settings.value = _settings.value.copy(autoUpdateHours = value)
        persist()
        startAutoUpdateLoop()
    }

    /**
     * 订阅定时更新：进程内循环，每 [AUTO_UPDATE_TICK_MS] 检查一次是否有 URL 订阅到期。
     * 到期判断看 [ProxyProfile.updatedAt]，所以杀进程/重启后不会重新等满一个间隔。
     */
    private fun startAutoUpdateLoop() {
        autoUpdateJob?.cancel()
        autoUpdateJob = null
        if (!initialized || _settings.value.autoUpdateHours <= 0) return
        autoUpdateJob = scope.launch {
            while (isActive) {
                runAutoUpdateOnce()
                delay(AUTO_UPDATE_TICK_MS)
            }
        }
    }

    private suspend fun runAutoUpdateOnce() {
        val hours = _settings.value.autoUpdateHours
        if (hours <= 0) return
        val intervalMs = hours.toLong() * 60L * 60_000L
        val now = System.currentTimeMillis()
        val due = _profiles.value.filter {
            !it.sourceUrl.isNullOrBlank() && now - it.updatedAt >= intervalMs
        }
        for (profile in due) {
            try {
                refreshProfile(profile.id)
            } catch (th: CancellationException) {
                throw th
            } catch (th: Throwable) {
                AppLog.d("ProxyController", "auto update ${profile.id} failed: ${th.message}")
            }
        }
    }

    fun setDomesticDirect(enabled: Boolean) {
        if (_settings.value.domesticDirect == enabled) return
        _settings.value = _settings.value.copy(domesticDirect = enabled)
        persist()
        applyConfigChange()
    }

    fun setActiveProfile(id: String) {
        if (_settings.value.activeProfileId == id) return
        if (_profiles.value.none { it.id == id }) return
        _settings.value = _settings.value.copy(activeProfileId = id, group = null, node = null)
        persist()
        if (_settings.value.enabled) applyConfigChange()
    }

    /**
     * 换分组：只把顶层选择器指向新分组，不重启内核。
     * 早先这里走 restartInternal()，切换期间配置重写、进程重启、端口重新监听，
     * 中间几秒所有流量回直连，正在播的视频必断。
     */
    fun selectGroup(name: String) {
        if (_settings.value.group == name) return
        _settings.value = _settings.value.copy(group = name, node = null)
        persist()
        if (_state.value !is ProxyState.Running) return
        val current = api ?: return
        scope.launch {
            if (current.select(TOP_GROUP, name)) {
                refreshGroups()
            } else if (_settings.value.enabled) {
                // 内核不认这个名字（或还是旧配置），退回整核重启兜底。
                restartInternal()
            }
        }
    }

    fun selectNode(group: String, node: String) {
        _settings.value = _settings.value.copy(group = group, node = node)
        persist()
        val current = api ?: return
        scope.launch {
            // 先让顶层选择器指到这个分组，再在分组里换节点；两步都是热操作，不用重启内核。
            current.select(TOP_GROUP, group)
            current.select(group, node)
            refreshGroups()
        }
    }

    fun refreshGroups() {
        val current = api ?: return
        if (_state.value !is ProxyState.Running) return
        scope.launch {
            val list = try {
                current.proxies()
            } catch (th: Throwable) {
                AppLog.e("ProxyController", th)
                emptyList()
            }
            if (list.isNotEmpty()) _groups.value = list
            syncSelectionFromGroups(list)
        }
    }

    /**
     * 全量测速：并发测一个分组的所有节点，每出一个结果回调一次 [onResult]，
     * 全部完成后返回 node -> 延迟（null = 失败）。
     * 探测点各 3 秒封顶 + 并发 8：几十个节点的分组最坏一分多钟，正常几百毫秒一个。
     *
     * 两个不能省的地方：
     * - 必须切 Dispatchers.IO：这是阻塞的 OkHttp 调用，跑在主线程会抛
     *   NetworkOnMainThreadException，被 delayOnce 吞掉后所有节点都变 null。
     * - 结果不能用 ConcurrentHashMap<String, Int?>：它禁止 null 值，某个节点
     *   测不通（返回 null）就会 NPE 直接闪退。改用 async 收集 Pair，toMap 允许 null。
     */
    suspend fun testAllDelays(
        group: String?,
        onResult: (String, Int?) -> Unit = { _, _ -> },
    ): Map<String, Int?> {
        val current = api ?: return emptyMap()
        val nodes = _groups.value.firstOrNull { it.name == group }?.nodes.orEmpty()
        if (nodes.isEmpty()) return emptyMap()
        return withContext(Dispatchers.IO) {
            val semaphore = Semaphore(BATCH_DELAY_PARALLELISM)
            coroutineScope {
                nodes.map { node ->
                    async {
                        semaphore.withPermit {
                            val ms = current.delay(node, BATCH_DELAY_TIMEOUT_MS)
                            onResult(node, ms)
                            node to ms
                        }
                    }
                }.awaitAll().toMap()
            }
        }
    }

    fun logTail(maxLines: Int = 300): String {
        return store?.logTail(maxLines).orEmpty()
    }

    /** 用户主动导出诊断：core.log + 当前 config.yaml，便于排查内核启动失败。 */
    fun exportDiagnostics(): String? {
        val currentStore = store ?: return null
        return try {
            val dir = File(Environment.getExternalStorageDirectory(), "AVBox/log")
            if (!dir.isDirectory && !dir.mkdirs()) return null
            var copied = false
            if (currentStore.logFile.isFile) {
                currentStore.logFile.copyTo(File(dir, "proxy-core.log"), overwrite = true)
                copied = true
            }
            if (currentStore.configFile.isFile) {
                currentStore.configFile.copyTo(File(dir, "proxy-config.yaml"), overwrite = true)
                copied = true
            }
            val profile = activeProfile()
            if (profile != null) {
                val text = currentStore.readProfile(profile)
                if (text != null) {
                    File(dir, "proxy-profile.yaml").writeText(text)
                    copied = true
                }
            }
            if (copied) dir.absolutePath else null
        } catch (th: Throwable) {
            AppLog.e("ProxyController", th)
            null
        }
    }

    fun webViewProxySupported(): Boolean = ProxyWebView.isSupported()

    fun coreAvailable(): Boolean = engine?.exists() == true

    /**
     * 供本地备份 / 设置同步打包：`filesDir/proxy` 里决定代理形态的文件
     * （state.json + profiles + providers）。运行态（config.yaml / logs / core.pid）不参与。
     * 未初始化时返回空表 —— 打包方据此认定"本机没有代理配置"，不会写入空快照覆盖远端。
     */
    suspend fun exportConfigFiles(): Map<String, String> = withContext(Dispatchers.IO) {
        val currentStore = store ?: return@withContext emptyMap()
        try {
            currentStore.ensureDirs()
            ProxyConfigArchive.read(currentStore.root)
        } catch (th: Throwable) {
            AppLog.e("ProxyController", th)
            emptyMap()
        }
    }

    /**
     * 恢复代理配置：整体替换 `filesDir/proxy` 里的订阅文件，丢弃内存旧状态并重建内核。
     * 只改磁盘不行 —— 内存里的 `_settings` / `_profiles` 与运行中的内核都还指着旧配置。
     * 落盘走 IO 线程：调用方多在 Main（设置同步的 ViewModel）。
     *
     * @return 是否真的写入了文件（false = 没有可恢复内容或未初始化）
     */
    suspend fun applyConfigFiles(files: Map<String, String>): Boolean = withContext(Dispatchers.IO) {
        if (files.isEmpty()) return@withContext false
        val currentStore = store ?: return@withContext false
        try {
            currentStore.ensureDirs()
            val written = ProxyConfigArchive.write(currentStore.root, files)
            if (written == 0) return@withContext false
            reloadFromStore(written)
            true
        } catch (th: Throwable) {
            AppLog.e("ProxyController", th)
            false
        }
    }

    /**
     * 磁盘上的代理配置被外部改写（备份恢复 / 设置同步）后重建运行态：
     * 停内核 → 重新读 state.json 与 profiles → 按「开关 + 有可用订阅」决定是否重启。
     * 端口/密钥沿用 [lastMixedPort] 那套，重启后端口通常不变，WebView 与 Python 环境不用重设。
     */
    private fun reloadFromStore(written: Int) {
        startJob?.cancel()
        startJob = null
        generation++
        val token = generation
        restartAttempts = 0
        api = null
        ProxyRuntime.clear()
        ProxyWebView.clear()
        _groups.value = emptyList()
        _state.value = ProxyState.Stopping
        _busy.value = true
        scope.launch {
            engine?.stop()
            val currentStore = store
            if (currentStore == null || token != generation) {
                _busy.value = false
                return@launch
            }
            val loaded = try {
                currentStore.load()
            } catch (th: Throwable) {
                AppLog.e("ProxyController", th)
                PersistedProxyState()
            }
            val profiles = loaded.profiles.filter { currentStore.profileFile(it).isFile }
            _profiles.value = profiles
            // Gson 对缺字段会给非空 Kotlin 属性塞 null，直接整体赋值后再 orEmpty 清洗
            _settings.value = loaded.settings.copy(
                directDomains = loaded.settings.directDomains.orEmpty(),
                directIps = loaded.settings.directIps.orEmpty(),
            )
            _busy.value = false
            val active = profiles.firstOrNull { it.id == loaded.settings.activeProfileId }
            AppLog.d("ProxyController", "config restored: files=$written profiles=${profiles.size} enabled=${_settings.value.enabled}")
            if (_settings.value.enabled && active != null) {
                startJob = null
                startInternal()
            } else {
                if (_settings.value.enabled) {
                    _settings.value = _settings.value.copy(enabled = false)
                    persist()
                }
                _state.value = ProxyState.Disabled
                notifyListeners()
            }
        }
    }

    suspend fun importFromUrl(name: String, url: String): ProxyProfile = withContext(Dispatchers.IO) {
        if (!initialized) throw IllegalStateException("proxy not initialized")
        _busy.value = true
        try {
            val fetch = SubscriptionFetcher.fetch(url)
            val imported = ProfileImporter.normalize(fetch.text)
            val profile = saveImported(
                name = name.ifBlank { Uri.parse(url).host ?: "subscription" },
                sourceUrl = url,
                imported = imported,
                userInfo = fetch.userInfo,
            )
            afterProfileChanged(profile)
            profile
        } finally {
            _busy.value = false
        }
    }

    suspend fun importFromText(name: String, text: String): ProxyProfile = withContext(Dispatchers.IO) {
        if (!initialized) throw IllegalStateException("proxy not initialized")
        _busy.value = true
        try {
            val imported = ProfileImporter.normalize(text)
            val profile = saveImported(
                name = name.ifBlank { "manual" },
                sourceUrl = null,
                imported = imported,
                userInfo = null,
            )
            afterProfileChanged(profile)
            profile
        } finally {
            _busy.value = false
        }
    }

    suspend fun refreshProfile(id: String): ProxyProfile = withContext(Dispatchers.IO) {
        val target = _profiles.value.firstOrNull { it.id == id } ?: throw IllegalArgumentException("profile not found")
        val url = target.sourceUrl ?: throw IllegalArgumentException("manual profile")
        _busy.value = true
        try {
            val fetch = SubscriptionFetcher.fetch(url)
            val imported = ProfileImporter.normalize(fetch.text)
            store?.clearProviders()
            val updated = target.copy(
                fileName = store?.writeProfile(target.id, imported.yaml) ?: target.fileName,
                kind = imported.kind,
                updatedAt = System.currentTimeMillis(),
                userInfo = fetch.userInfo,
                nodeCount = imported.nodeCount,
            )
            _profiles.value = _profiles.value.map { if (it.id == id) updated else it }
            persist()
            afterProfileChanged(updated)
            updated
        } finally {
            _busy.value = false
        }
    }

    /** 编辑弹层预填内容：URL 订阅返回地址，手动导入的返回已落盘的配置文本。 */
    suspend fun profileContent(id: String): String? = withContext(Dispatchers.IO) {
        val target = _profiles.value.firstOrNull { it.id == id } ?: return@withContext null
        store?.readProfile(target)
    }

    /**
     * 编辑订阅：id、排序位置不变，只改名称和/或内容。
     * 内容没变就只改名字 —— 不发网络请求、不重建配置，避免改个错别字把当前节点顶掉；
     * 内容变了沿用导入口径：http(s) 开头当地址重新拉取，否则当配置文本重新解析。
     */
    suspend fun updateProfile(id: String, name: String, input: String): ProxyProfile =
        withContext(Dispatchers.IO) {
            if (!initialized) throw IllegalStateException("proxy not initialized")
            val target = _profiles.value.firstOrNull { it.id == id }
                ?: throw IllegalArgumentException("profile not found")
            val currentStore = store ?: throw IllegalStateException("store missing")
            val text = input.trim()
            val newName = name.trim().ifBlank { target.name }
            val unchanged = text.isEmpty() ||
                text == target.sourceUrl ||
                text == currentStore.readProfile(target)?.trim()
            _busy.value = true
            try {
                if (unchanged) {
                    if (newName == target.name) return@withContext target
                    val renamed = target.copy(name = newName)
                    _profiles.value = _profiles.value.map { if (it.id == id) renamed else it }
                    persist()
                    return@withContext renamed
                }
                val url = text.takeIf {
                    it.startsWith("http://", true) || it.startsWith("https://", true)
                }
                val fetch = url?.let { SubscriptionFetcher.fetch(it) }
                val imported = ProfileImporter.normalize(fetch?.text ?: text)
                currentStore.clearProviders()
                val updated = target.copy(
                    name = newName,
                    kind = imported.kind,
                    sourceUrl = url,
                    fileName = currentStore.writeProfile(target.id, imported.yaml),
                    updatedAt = System.currentTimeMillis(),
                    userInfo = fetch?.userInfo,
                    nodeCount = imported.nodeCount,
                )
                _profiles.value = _profiles.value.map { if (it.id == id) updated else it }
                persist()
                afterProfileChanged(updated)
                updated
            } finally {
                _busy.value = false
            }
        }

    fun deleteProfile(id: String) {
        val target = _profiles.value.firstOrNull { it.id == id } ?: return
        store?.deleteProfile(target)
        val remaining = _profiles.value.filterNot { it.id == id }
        _profiles.value = remaining
        var next = _settings.value
        if (next.activeProfileId == id) {
            next = next.copy(activeProfileId = remaining.firstOrNull()?.id, group = null, node = null)
            if (remaining.isEmpty()) next = next.copy(enabled = false)
            _settings.value = next
        }
        persist()
        if (remaining.isEmpty()) stopInternal() else if (_settings.value.enabled) applyConfigChange()
    }

    private fun saveImported(
        name: String,
        sourceUrl: String?,
        imported: ImportedProfile,
        userInfo: SubscriptionUserInfo?,
    ): ProxyProfile {
        val currentStore = store ?: throw IllegalStateException("store missing")
        val id = currentStore.newId()
        val fileName = currentStore.writeProfile(id, imported.yaml)
        val profile = ProxyProfile(
            id = id,
            name = name,
            kind = imported.kind,
            sourceUrl = sourceUrl,
            fileName = fileName,
            updatedAt = System.currentTimeMillis(),
            userInfo = userInfo,
            nodeCount = imported.nodeCount,
        )
        _profiles.value = _profiles.value + profile
        if (_settings.value.activeProfileId == null) {
            _settings.value = _settings.value.copy(activeProfileId = id)
        }
        persist()
        return profile
    }

    private fun afterProfileChanged(profile: ProxyProfile) {
        if (_settings.value.activeProfileId == profile.id && _settings.value.enabled) {
            applyConfigChange()
        }
    }

    private fun restartIfRunning() {
        if (_state.value is ProxyState.Running || _state.value is ProxyState.Starting) {
            restartInternal()
        } else if (_settings.value.enabled) {
            startInternal()
        }
    }

    private fun startInternal() {
        if (!initialized) return
        if (startJob?.isActive == true) return
        generation++
        val token = generation
        _lastError.value = null
        _state.value = ProxyState.Starting
        _busy.value = true
        startJob = scope.launch {
            try {
                doStart(token)
            } catch (th: Throwable) {
                AppLog.e("ProxyController", th)
                fail(token, "start_error")
            }
        }
    }

    private suspend fun doStart(token: Int) {
        val currentStore = store ?: run {
            fail(token, "store_missing")
            return
        }
        if (!_settings.value.enabled) {
            if (token == generation) _state.value = ProxyState.Disabled
            _busy.value = false
            return
        }
        if (activeProfile() == null) {
            fail(token, "no_profile")
            return
        }
        if (!engineAvailable()) {
            fail(token, "core_missing")
            return
        }

        // 端口/密钥优先复用上次成功的那一套：端口不变，WebView override、Python 环境变量
        // 都不用重设，也不会出现「旧端口刚释放就被别人抢走」的空窗。
        val ports = allocatePorts() ?: run {
            fail(token, "port_unavailable")
            return
        }
        val secret = coreSecret ?: UUID.randomUUID().toString().replace("-", "")
        val rendered = renderConfig(
            currentStore = currentStore,
            mixedPort = ports.mixed,
            controllerPort = ports.controller,
            secret = secret,
            prefetchProviders = true,
        )
        if (token != generation) {
            _busy.value = false
            return
        }
        val built = when (rendered) {
            is RenderResult.Failed -> {
                fail(token, rendered.reason)
                return
            }

            is RenderResult.Ok -> rendered.built
        }

        _groups.value = built.groups
        if (_settings.value.group != built.selectedGroup) {
            _settings.value = _settings.value.copy(group = built.selectedGroup, node = null)
            persist()
        }

        AppLog.d(
            "ProxyController",
            "starting core proxies=${built.proxyCount} " +
                "domestic=${_settings.value.domesticDirect} ports=${ports.mixed}/${ports.controller}",
        )
        val started = engine?.start(currentStore.configFile) == true
        if (!started) {
            fail(token, "core_start_failed")
            return
        }
        when (waitForPort(ports.mixed, 20_000)) {
            WaitResult.READY -> Unit
            WaitResult.EXITED -> {
                fail(token, "engine_exited")
                return
            }
            WaitResult.TIMEOUT -> {
                fail(token, "start_timeout")
                return
            }
        }
        if (token != generation || !_settings.value.enabled) {
            engine?.stop()
            ProxyRuntime.clear()
            _busy.value = false
            return
        }
        lastMixedPort = ports.mixed
        lastControllerPort = ports.controller
        coreSecret = secret
        ProxyRuntime.activate(ports.mixed)
        api = EngineApi(ports.controller, secret)
        _state.value = ProxyState.Running(ports.mixed)
        _lastError.value = null
        _busy.value = false
        restartAttempts = 0
        ProxyWebView.apply(ports.mixed)
        notifyListeners()
        refreshGroups()
        scope.launch {
            // 内核刚起来时控制器可能还没就绪，稍等再拉分组；顺手回放上次选的分组/节点。
            delay(900)
            if (_state.value !is ProxyState.Running) return@launch
            applySelection()
        }
    }

    /**
     * 按设置回放一次选择：先把顶层 AVBOX 指向上次的分组，再在分组里选回上次的节点。
     * 只写 state.json 不回放的话，内核会用它自己 cache.db 里的旧选择，
     * 表现为「我明明选了 X，开起来是 Y」。
     */
    private suspend fun applySelection() {
        val current = api ?: return
        val group = _settings.value.group ?: return
        if (!current.select(TOP_GROUP, group)) return
        val node = _settings.value.node
        val known = _groups.value.firstOrNull { it.name == group }
        // url-test 自动选择组不回放节点：手动 PUT 会把它钉死在某个节点上，自动切换就失效了。
        if (known != null && !known.selectable) {
            refreshGroups()
            return
        }
        if (node == null) {
            refreshGroups()
            return
        }
        if (known != null && known.nodes.isNotEmpty() && node !in known.nodes) {
            // 节点已不在这个分组里（订阅换了），保留分组选择即可。
            refreshGroups()
            return
        }
        current.select(group, node)
        refreshGroups()
    }

    private sealed interface RenderResult {
        data class Ok(val built: BuiltConfig) : RenderResult
        data class Failed(val reason: String) : RenderResult
    }

    /**
     * 生成并落盘 config.yaml。
     * [prefetchProviders] 为 false 时只用本地已缓存的 provider 文件——热重载不该再打一次网络。
     */
    private suspend fun renderConfig(
        currentStore: ProxyStore,
        mixedPort: Int,
        controllerPort: Int,
        secret: String,
        prefetchProviders: Boolean,
    ): RenderResult {
        val profile = activeProfile() ?: return RenderResult.Failed("no_profile")
        currentStore.ensureRuleAssets()
        val raw = currentStore.readProfile(profile) ?: return RenderResult.Failed("profile_missing")
        val parsed = ClashProfileParser.parse(raw)
        if (parsed == null) {
            AppLog.d("ProxyController", "profile parse failed: ${profile.fileName} len=${raw.length}")
            return RenderResult.Failed("config_invalid")
        }
        val providerFiles = if (prefetchProviders) {
            prefetchProviderFiles(currentStore, parsed.providers)
        } else {
            cachedProviderFiles(currentStore, parsed.providers)
        }
        val built = MihomoConfigBuilder.build(
            profile = parsed,
            providerFiles = providerFiles,
            settings = _settings.value,
            mixedPort = mixedPort,
            controllerPort = controllerPort,
            secret = secret,
            rulesDir = currentStore.rulesDir,
        )
        if (built.proxyCount == 0 && providerFiles.isEmpty()) return RenderResult.Failed("no_proxy")
        currentStore.writeConfig(built.yaml)
        return RenderResult.Ok(built)
    }

    private suspend fun cachedProviderFiles(
        currentStore: ProxyStore,
        providers: Map<String, Map<String, Any?>>,
    ): Map<String, File> {
        val result = LinkedHashMap<String, File>()
        for (name in providers.keys) {
            val file = currentStore.providerFile(name)
            if (isUsableProvider(file)) result[name] = file
        }
        return result
    }

    /**
     * provider 并发预取。串行时每个 provider 最长等 70s，三个就够把 Starting 卡三分多钟；
     * 现在单个 15s、整批 45s 封顶，拿不到的 provider 直接跳过，用剩下的照常启动。
     */
    private suspend fun prefetchProviderFiles(
        currentStore: ProxyStore,
        providers: Map<String, Map<String, Any?>>,
    ): Map<String, File> = coroutineScope {
        val result = LinkedHashMap<String, File>()
        val pending = ArrayList<Pair<String, String>>()
        for ((name, provider) in providers) {
            val cached = currentStore.providerFile(name)
            if (isUsableProvider(cached)) {
                result[name] = cached
                continue
            }
            if (cached.isFile) cached.delete()
            val url = provider["url"] as? String
            if (url.isNullOrBlank()) continue
            pending.add(name to url)
        }
        if (pending.isEmpty()) return@coroutineScope result
        val fetched = withTimeoutOrNull(PROVIDER_BATCH_TIMEOUT_MS) {
            pending.map { (name, url) ->
                async {
                    val text = try {
                        SubscriptionFetcher.fetchText(url, PROVIDER_ITEM_TIMEOUT_MS)
                    } catch (th: CancellationException) {
                        throw th
                    } catch (th: Throwable) {
                        null
                    }
                    name to text
                }
            }.awaitAll()
        }.orEmpty()
        for ((name, text) in fetched) {
            if (text.isNullOrBlank()) {
                AppLog.d("ProxyController", "provider $name failed")
                continue
            }
            if (ClashProfileParser.parse(text)?.proxies?.isNotEmpty() != true) {
                AppLog.d("ProxyController", "provider $name empty")
                continue
            }
            val relative = currentStore.writeProvider(name, text)
            result[name] = File(currentStore.root, relative)
        }
        result
    }

    private suspend fun isUsableProvider(file: File): Boolean {
        if (!file.isFile || file.length() <= 0L) return false
        return withContext(Dispatchers.IO) {
            val text = try {
                file.readText()
            } catch (_: Throwable) {
                ""
            }
            ClashProfileParser.parse(text)?.proxies?.isNotEmpty() == true
        }
    }

    private class Ports(val mixed: Int, val controller: Int)

    /**
     * 端口复用：上次成功启动的 mixed 端口还空闲就继续用。
     * 端口频繁变动会带来一串副作用——WebView override 要重设、Python 环境变量要重设、
     * 重设的空窗里请求全打到旧端口。
     */
    private fun allocatePorts(): Ports? {
        val previousMixed = lastMixedPort
        val previousController = lastControllerPort
        if (previousMixed > 0 && previousController > 0 && previousMixed != previousController &&
            isPortFree(previousMixed) && isPortFree(previousController)
        ) {
            return Ports(previousMixed, previousController)
        }
        val mixed = freePort()
        var controller = freePort()
        var attempts = 0
        while (mixed > 0 && controller == mixed && attempts < 5) {
            controller = freePort()
            attempts++
        }
        if (mixed <= 0 || controller <= 0 || mixed == controller) return null
        return Ports(mixed, controller)
    }

    private fun isPortFree(port: Int): Boolean {
        return try {
            ServerSocket(port, 0, InetAddress.getByName("127.0.0.1")).use { true }
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * 规则/节点变了但端口和密钥不用变：优先热重载，失败才整核重启。
     * 热重载时内核不退出、监听端口不变，正在播的视频不会被掐断。
     */
    private fun applyConfigChange() {
        if (!_settings.value.enabled) return
        val current = api
        val currentStore = store
        val mixedPort = lastMixedPort
        val controllerPort = lastControllerPort
        val secret = coreSecret
        if (_state.value !is ProxyState.Running || current == null || currentStore == null ||
            mixedPort <= 0 || controllerPort <= 0 || secret == null
        ) {
            restartIfRunning()
            return
        }
        startJob?.cancel()
        generation++
        val token = generation
        _busy.value = true
        startJob = scope.launch {
            val rendered = try {
                renderConfig(currentStore, mixedPort, controllerPort, secret, prefetchProviders = false)
            } catch (th: CancellationException) {
                throw th
            } catch (th: Throwable) {
                AppLog.e("ProxyController", th)
                RenderResult.Failed("start_error")
            }
            if (token != generation) return@launch
            if (rendered !is RenderResult.Ok) {
                AppLog.d("ProxyController", "hot reload unavailable: ${(rendered as RenderResult.Failed).reason}")
                _busy.value = false
                scope.launch { restartInternal() }
                return@launch
            }
            val built = rendered.built
            if (!current.reload(currentStore.configFile)) {
                AppLog.d("ProxyController", "hot reload rejected, restart core")
                _busy.value = false
                scope.launch { restartInternal() }
                return@launch
            }
            _groups.value = built.groups
            if (_settings.value.group != built.selectedGroup) {
                _settings.value = _settings.value.copy(group = built.selectedGroup, node = null)
                persist()
            }
            _busy.value = false
            notifyListeners()
            // 重载会按配置重建分组，AVBOX 的指向被重置，得再回放一次。
            applySelection()
        }
    }

    private fun stopInternal() {
        generation++
        val token = generation
        restartAttempts = 0
        startJob?.cancel()
        startJob = null
        _state.value = ProxyState.Stopping
        // 先切断路由，新请求立刻不再打到即将退出的端口；
        // 进程回收放后台：engine.stop() 要等 mihomo 退出（最长 3 秒），不能在调用线程上等。
        api = null
        ProxyRuntime.clear()
        ProxyWebView.clear()
        _groups.value = emptyList()
        _busy.value = false
        val target = engine
        scope.launch {
            // 期间又被 startInternal 顶掉时交给新启动的 killStale 清理，避免误杀新进程。
            if (token == generation) target?.stop()
        }
        _state.value = ProxyState.Disabled
        notifyListeners()
    }

    private fun restartInternal() {
        if (!_settings.value.enabled) return
        startJob?.cancel()
        startJob = null
        generation++
        val token = generation
        _state.value = ProxyState.Starting
        _busy.value = true
        startJob = scope.launch {
            engine?.stop()
            api = null
            ProxyRuntime.clear()
            ProxyWebView.clear()
            delay(200)
            if (token != generation || !_settings.value.enabled) return@launch
            try {
                doStart(token)
            } catch (th: Throwable) {
                AppLog.e("ProxyController", th)
                fail(token, "start_error")
            }
        }
    }

    private fun onEngineExit() {
        if (!_settings.value.enabled) {
            _state.value = ProxyState.Disabled
            _busy.value = false
            notifyListeners()
            return
        }
        ProxyRuntime.clear()
        ProxyWebView.clear()
        api = null
        if (restartAttempts >= 3) {
            fail(generation, "engine_exited")
            return
        }
        restartAttempts++
        _state.value = ProxyState.Starting
        _busy.value = true
        startJob = scope.launch {
            delay(800)
            if (!_settings.value.enabled) return@launch
            generation++
            val token = generation
            try {
                doStart(token)
            } catch (th: Throwable) {
                AppLog.e("ProxyController", th)
                fail(token, "start_error")
            }
        }
    }

    private fun fail(token: Int, reason: String) {
        if (token != generation) return
        val tail = store?.logTail(40).orEmpty()
        if (tail.isNotBlank()) {
            AppLog.d("ProxyController", "core failed ($reason):\n$tail")
        }
        engine?.stop()
        api = null
        ProxyRuntime.clear()
        ProxyWebView.clear()
        _groups.value = emptyList()
        _state.value = ProxyState.Failed(reason)
        _lastError.value = reason
        _busy.value = false
        notifyListeners()
    }

    private fun engineAvailable(): Boolean = engine?.exists() == true

    private fun activeProfile(): ProxyProfile? {
        val id = _settings.value.activeProfileId ?: return null
        return _profiles.value.firstOrNull { it.id == id }
    }

    private fun persist() {
        val current = store ?: return
        current.save(PersistedProxyState(_settings.value, _profiles.value))
    }

    private fun syncSelectionFromGroups(list: List<ProxyGroup>) {
        if (list.isEmpty()) return
        val currentGroup = _settings.value.group?.let { name -> list.firstOrNull { it.name == name } }
            ?: list.firstOrNull { it.selectable && it.name != "GLOBAL" }
        if (currentGroup == null) return
        var next = _settings.value
        if (next.group != currentGroup.name) {
            next = next.copy(group = currentGroup.name, node = currentGroup.now)
        } else if (!currentGroup.selectable) {
            // 自动选择组的 now 由内核随时改写，跟着它走，UI 才显示「当前自动选中的节点」。
            next = next.copy(node = currentGroup.now)
        } else if (next.node == null && currentGroup.now != null) {
            next = next.copy(node = currentGroup.now)
        }
        if (next != _settings.value) {
            _settings.value = next
            persist()
        }
    }

    private enum class WaitResult { READY, EXITED, TIMEOUT }

    private fun waitForPort(port: Int, timeoutMs: Long): WaitResult {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (engine?.isRunning() == false) return WaitResult.EXITED
            try {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress("127.0.0.1", port), 300)
                    return WaitResult.READY
                }
            } catch (_: Throwable) {
                try {
                    Thread.sleep(120)
                } catch (_: InterruptedException) {
                    return WaitResult.EXITED
                }
            }
        }
        return WaitResult.TIMEOUT
    }

    private fun freePort(): Int {
        return try {
            ServerSocket(0, 0, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        } catch (_: Throwable) {
            -1
        }
    }

    private fun notifyListeners() {
        for (listener in listeners) {
            try {
                listener()
            } catch (th: Throwable) {
                AppLog.e("ProxyController", th)
            }
        }
    }
}
