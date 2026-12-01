package com.github.avbox.osc.proxy

import android.content.Context
import android.net.Uri
import android.os.Environment
import com.github.avbox.osc.util.AppLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 代理总控：配置生成、进程启停、节点/分组、订阅导入。
 * UI 只读这里的 StateFlow；所有写操作都走本对象的方法。
 */
object ProxyController {

    const val CORE_VERSION: String = "1.19.34"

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

    private var api: EngineApi? = null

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
        )
        engine = ProxyEngine(appContext, created, scope) { onEngineExit() }
        initialized = true

        if (loaded.settings.enabled && active != null) {
            startInternal()
        } else if (loaded.settings.enabled) {
            _settings.value = loaded.settings.copy(enabled = false)
            persist()
            _state.value = ProxyState.Disabled
        }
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
        restartIfRunning()
        return true
    }

    fun removeDirectDomain(domain: String) {
        val next = _settings.value.directDomains.orEmpty().filterNot { it.equals(domain, true) }
        if (next.size == _settings.value.directDomains.orEmpty().size) return
        _settings.value = _settings.value.copy(directDomains = next)
        persist()
        restartIfRunning()
    }

    fun setDomesticDirect(enabled: Boolean) {
        if (_settings.value.domesticDirect == enabled) return
        _settings.value = _settings.value.copy(domesticDirect = enabled)
        persist()
        if (_state.value is ProxyState.Running) restartInternal()
    }

    fun setActiveProfile(id: String) {
        if (_settings.value.activeProfileId == id) return
        if (_profiles.value.none { it.id == id }) return
        _settings.value = _settings.value.copy(activeProfileId = id, group = null, node = null)
        persist()
        if (_settings.value.enabled) restartIfRunning()
    }

    fun selectGroup(name: String) {
        if (_settings.value.group == name) return
        _settings.value = _settings.value.copy(group = name, node = null)
        persist()
        if (_state.value is ProxyState.Running) restartInternal()
    }

    fun selectNode(group: String, node: String) {
        _settings.value = _settings.value.copy(group = group, node = node)
        persist()
        val current = api ?: return
        scope.launch {
            if (current.select(group, node)) refreshGroups()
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

    suspend fun testDelay(node: String): Int? {
        val current = api ?: return null
        return withContext(Dispatchers.IO) { current.delay(node) }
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
            if (copied) dir.absolutePath else null
        } catch (th: Throwable) {
            AppLog.e("ProxyController", th)
            null
        }
    }

    fun webViewProxySupported(): Boolean = ProxyWebView.isSupported()

    fun coreAvailable(): Boolean = engine?.exists() == true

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
        if (remaining.isEmpty()) stopInternal() else if (_settings.value.enabled) restartIfRunning()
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
            restartIfRunning()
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
        val profile = activeProfile() ?: run {
            fail(token, "no_profile")
            return
        }
        currentStore.ensureRuleAssets()
        val raw = currentStore.readProfile(profile) ?: run {
            fail(token, "profile_missing")
            return
        }
        val parsed = ClashProfileParser.parse(raw) ?: run {
            fail(token, "config_invalid")
            return
        }
        if (!engineAvailable()) {
            fail(token, "core_missing")
            return
        }

        val mixedPort = freePort()
        var controllerPort = freePort()
        var attempts = 0
        while (mixedPort > 0 && controllerPort == mixedPort && attempts < 5) {
            controllerPort = freePort()
            attempts++
        }
        if (mixedPort <= 0 || controllerPort <= 0 || mixedPort == controllerPort) {
            fail(token, "port_unavailable")
            return
        }
        val secret = UUID.randomUUID().toString().replace("-", "")

        val providerFiles = LinkedHashMap<String, File>()
        for ((providerName, provider) in parsed.providers) {
            val cached = currentStore.providerFile(providerName)
            if (cached.isFile && cached.length() > 0L) {
                val cachedText = try {
                    cached.readText()
                } catch (_: Throwable) {
                    ""
                }
                if (ClashProfileParser.parse(cachedText)?.proxies?.isNotEmpty() == true) {
                    providerFiles[providerName] = cached
                    continue
                }
                cached.delete()
            }
            val url = provider["url"] as? String
            if (url.isNullOrBlank()) continue
            try {
                val text = SubscriptionFetcher.fetchText(url)
                if (ClashProfileParser.parse(text)?.proxies?.isNotEmpty() != true) {
                    AppLog.d("ProxyController", "provider $providerName empty")
                    continue
                }
                val relative = currentStore.writeProvider(providerName, text)
                providerFiles[providerName] = File(currentStore.root, relative)
            } catch (th: Throwable) {
                AppLog.d("ProxyController", "provider $providerName failed")
            }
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
        if (built.proxyCount == 0 && providerFiles.isEmpty()) {
            fail(token, "no_proxy")
            return
        }
        if (token != generation) {
            _busy.value = false
            return
        }
        currentStore.writeConfig(built.yaml)
        _groups.value = built.groups
        if (_settings.value.group != built.selectedGroup) {
            _settings.value = _settings.value.copy(group = built.selectedGroup, node = null)
            persist()
        }

        AppLog.d(
            "ProxyController",
            "starting core proxies=${built.proxyCount} providers=${providerFiles.size} " +
                "domestic=${_settings.value.domesticDirect} ports=$mixedPort/$controllerPort",
        )
        val started = engine?.start(currentStore.configFile) == true
        if (!started) {
            fail(token, "core_start_failed")
            return
        }
        when (waitForPort(mixedPort, 20_000)) {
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
        ProxyRuntime.activate(mixedPort)
        api = EngineApi(controllerPort, secret)
        _state.value = ProxyState.Running(mixedPort)
        _lastError.value = null
        _busy.value = false
        restartAttempts = 0
        ProxyWebView.apply(mixedPort)
        notifyListeners()
        refreshGroups()
        scope.launch {
            delay(900)
            if (_state.value is ProxyState.Running) refreshGroups()
        }
    }

    private fun stopInternal() {
        generation++
        restartAttempts = 0
        startJob?.cancel()
        startJob = null
        _state.value = ProxyState.Stopping
        engine?.stop()
        api = null
        ProxyRuntime.clear()
        ProxyWebView.clear()
        _groups.value = emptyList()
        _state.value = ProxyState.Disabled
        _busy.value = false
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
