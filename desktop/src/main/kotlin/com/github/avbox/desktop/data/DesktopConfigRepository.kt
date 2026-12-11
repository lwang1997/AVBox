package com.github.avbox.desktop.data

import com.github.avbox.osc.api.ConfigFetcher
import com.github.avbox.osc.api.ConfigParser
import com.github.avbox.osc.bean.LiveChannelGroup
import com.github.avbox.osc.bean.SourceBean
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.DefaultConfig
import com.github.avbox.osc.util.KV
import com.github.avbox.osc.util.KVKeys
import com.github.avbox.osc.util.UriUtils
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.function.Supplier

/**
 * 桌面端站点配置仓库（对应手机侧 `ApiConfig` 的**配置装载**部分）。
 *
 * 上游桌面版同样是「KV 里读 api_url → 拉配置 → 解析站点」，与手机端共用 `:core` 的
 * [ConfigParser] / [ConfigFetcher]，因此解析结果逐字段一致；差别只在于：
 *  - 手机侧 `ApiConfig` 还兼管 Spider 引擎、直播、代理规则、解析线路等 Android 专有内容；
 *  - 桌面侧只需要「站点列表 + 当前首页源」，其余交给 [DesktopSourceClient]。
 *
 * 磁盘缓存写 `~/.avbox/config_cache.json`（含来源 url），换源时自动失效。
 */
class DesktopConfigRepository(val dataDir: File) {

    private val cacheFile: File = File(dataDir, "config_cache.json")
    private val cacheStampFile: File = File(dataDir, "config_cache.url")

    private var sites: List<SourceBean> = emptyList()

    /** 当前生效的直播频道分组（来自 `lives` 内联或独立直播源）。 */
    private var liveGroups: List<LiveChannelGroup> = emptyList()

    /** `lives.epg`：频道未单独配置 EPG 时使用的默认地址。 */
    private var defaultEpg: String = ""

    /** 点播配置内联的 `lives`，独立直播源为空/失败时回退。 */
    private var inlineLiveGroups: List<LiveChannelGroup> = emptyList()
    private var inlineLiveEpg: String = ""

    /** 点播配置里 `lives.url`（远程 live.txt/m3u），独立直播源为空时生效。 */
    private var inlineLiveUrl: String = ""

    private val liveCacheFile: File = File(dataDir, "live_cache.txt")
    private val liveCacheStampFile: File = File(dataDir, "live_cache.url")

    /** 最近一次成功解析用的真实 url（归一化后的）。 */
    var resolvedUrl: String = ""
        private set

    /** 配置顶层的 `spider`（全局动态 jar），已按配置地址解析成绝对地址。 */
    var spiderJar: String = ""
        private set

    /** 最近一次加载耗时（ms），诊断页用。 */
    var lastLoadMillis: Long = 0L
        private set

    /** 配置原文大小（字节），诊断页用。 */
    var lastLoadBytes: Int = 0
        private set

    val apiUrl: String
        get() = KV.get(KVKeys.API_URL, "")

    val loaded: Boolean
        get() = sites.isNotEmpty()

    fun sites(): List<SourceBean> = sites

    fun liveGroups(): List<LiveChannelGroup> = liveGroups

    fun defaultEpg(): String = defaultEpg

    /** 当前独立直播源地址（`live_api_url`），未配置时为空。 */
    val liveApiUrl: String
        get() = KV.get(KVKeys.LIVE_API_URL, "").trim()

    /** 实际生效的远程直播列表地址：独立直播源优先，其次点播配置里的 `lives.url`。 */
    fun liveSourceUrl(): String = liveApiUrl.ifEmpty { inlineLiveUrl }

    /** 切换独立直播源；传空串表示回到点播配置内联的 `lives`。 */
    fun switchLiveTo(url: String) {
        KV.put(KVKeys.LIVE_API_URL, url.trim())
        runCatching { liveCacheFile.delete() }
        runCatching { liveCacheStampFile.delete() }
        if (url.isBlank()) {
            liveGroups = inlineLiveGroups
            defaultEpg = inlineLiveEpg
        }
    }

    /** 重新拉取/解析直播源（配置页切换后调用；也供直播页刷新复用）。 */
    suspend fun loadLive(useCache: Boolean = true): Result<List<LiveChannelGroup>> =
        withContext(Dispatchers.IO) {
            refreshLive(useCache)
            Result.success(liveGroups)
        }

    fun find(key: String?): SourceBean? =
        if (key.isNullOrEmpty()) null else sites.firstOrNull { it.key == key }

    /**
     * 首页源的选择顺序：
     * 1. 上次在首页源抽屉里选中的站点（KV `desktop_home_source`）——桌面端专属，
     *    站点被删掉/隐藏后自动失效，回落到下面的配置规则；
     * 2. `indexs == 1`（配置里显式指定的首页源）；
     * 3. 第一个非隐藏源 / 第一个源。
     * 2、3 与手机端 `ApiConfig.homeSourceBean()` 完全一致。
     */
    fun homeSource(): SourceBean? {
        if (sites.isEmpty()) return null
        val remembered = rememberedSourceKey()
        if (remembered.isNotEmpty()) {
            sites.firstOrNull { it.key == remembered && !it.isHidden() }?.let { return it }
        }
        return sites.firstOrNull { it.isIndexSource && !it.isHidden() }
            ?: sites.firstOrNull { !it.isHidden() }
            ?: sites.first()
    }

    /** 上次选中站点的 key，未选过或读不到时为空串。 */
    fun rememberedSourceKey(): String =
        runCatching { KV.get<String>(KVKeys.DESKTOP_HOME_SOURCE, "").orEmpty().trim() }.getOrDefault("")

    /** 记住用户切换后的站点；传空表示清除（下次回到配置默认首页源）。 */
    fun rememberSource(key: String?) {
        val normalized = key?.trim().orEmpty()
        if (normalized.isEmpty()) {
            KV.delete(KVKeys.DESKTOP_HOME_SOURCE)
        } else {
            KV.put(KVKeys.DESKTOP_HOME_SOURCE, normalized)
        }
    }

    fun searchableSites(): List<SourceBean> = sites.filter { it.isSearchable() && !it.isHidden() }

    /** 切换配置地址：写入 KV（`api_url`），并清掉内存/磁盘缓存。 */
    fun switchTo(url: String) {
        KV.put(KVKeys.API_URL, url)
        // 换订阅配置后旧的站点 key 没有意义（往往会在新配置里撞到同名源），回到新配置的首页源。
        rememberSource(null)
        sites = emptyList()
        liveGroups = emptyList()
        defaultEpg = ""
        inlineLiveGroups = emptyList()
        inlineLiveEpg = ""
        inlineLiveUrl = ""
        resolvedUrl = ""
        DesktopParseConfig.beans = emptyList()
        runCatching { cacheFile.delete() }
        runCatching { cacheStampFile.delete() }
    }

    /**
     * 按当前 KV 的 `api_url` 装载配置。
     * @param useCache true 时先用磁盘缓存（且 url 未变），否则强制走网络。
     */
    suspend fun load(useCache: Boolean = true): Result<List<SourceBean>> {
        val apiUrl = apiUrl.trim()
        if (apiUrl.isEmpty()) {
            return Result.failure(IllegalStateException("未配置 api_url"))
        }
        return loadFrom(apiUrl, useCache)
    }

    suspend fun loadFrom(apiUrl: String, useCache: Boolean = true): Result<List<SourceBean>> =
        withContext(Dispatchers.IO) {
            val startedAt = System.currentTimeMillis()
            try {
                if (useCache) {
                    readUpstreamCache(apiUrl)?.let { cached ->
                        sites = cached
                        lastLoadMillis = System.currentTimeMillis() - startedAt
                        refreshLive(useCache = true)
                        AppLog.i("echo-desktop config upstream cache hit: " + cached.size + " sites")
                        return@withContext Result.success(cached)
                    }
                    readCache(apiUrl)?.let { cached ->
                        sites = cached
                        lastLoadMillis = System.currentTimeMillis() - startedAt
                        refreshLive(useCache = true)
                        AppLog.i("echo-desktop config cache hit: " + cached.size + " sites")
                        return@withContext Result.success(cached)
                    }
                }
                val resolved = ConfigParser.configUrl(apiUrl, Supplier { "" })
                resolvedUrl = resolved.url
                AppLog.i("echo-desktop config fetch " + resolved.url)
                val text = ConfigFetcher.fetchText(resolved.url)
                // 统一走 parse()：网络首次加载同样要解析顶层 `spider`（type=3 源的默认 jar）
                val parsed = parse(apiUrl, text)
                lastLoadMillis = System.currentTimeMillis() - startedAt
                writeCache(apiUrl, text)
                // 拿到新配置后同步刷新直播源（远程列表或内联 lives）
                refreshLive(useCache = false)
                AppLog.i("echo-desktop config ok: " + parsed.size + " sites, " + lastLoadMillis + " ms")
                Result.success(parsed)
            } catch (t: Throwable) {
                AppLog.e("echo-desktop config load failed: " + t.message)
                // 网络不通时退到上游桌面版写在同一份 kv.properties 里的配置快照
                readUpstreamCache(apiUrl)?.let { cached ->
                    sites = cached
                    refreshLive(useCache = true)
                    AppLog.i("echo-desktop config fallback to upstream cache: " + cached.size + " sites")
                    return@withContext Result.success(cached)
                }
                Result.failure(t)
            }
        }

    /**
     * 导入本地配置文件：解析成功后写入 `api_url` 与磁盘缓存，
     * 之后 [load] 会直接命中缓存，不必再走网络。
     */
    fun importLocal(path: String, text: String): Result<List<SourceBean>> = runCatching {
        val parsed = parse(path, text)
        KV.put(KVKeys.API_URL, path)
        // 同步上游快照，避免下次 useCache=true 时命中旧的 upstream 配置而不是本地文件。
        KV.put(KEY_UPSTREAM_JSON, text)
        KV.put(KEY_UPSTREAM_LABEL, path)
        writeCache(path, text)
        parsed
    }

    /** 只解析已有文本（诊断页/测试用）。 */
    fun parse(apiUrl: String, text: String): List<SourceBean> {
        resolvedUrl = ConfigParser.configUrl(apiUrl, Supplier { "" }).url
        // 与手机端 ConfigLoader 对齐：`./xxx.json` / `../yyy` 这类**相对配置地址**的字段值先补成绝对地址。
        // 否则 jar 源的 ext 会停在 `./XBPQ/雪糕影视.json`，csp_XBPQ.init 会按「name:value」内联格式解析 →
        // StringIndexOutOfBoundsException: Range [0, -1)；py 源的 api 也会因相对路径下载失败。
        val fixed = runCatching { ConfigParser.fixContentPath(resolvedUrl, text, Supplier { "" }) }
            .getOrDefault(text)
        lastLoadBytes = fixed.toByteArray(Charsets.UTF_8).size
        val root = JsonParser.parseString(ConfigParser.trimJsonObject(fixed)).asJsonObject
        spiderJar = resolveSpider(DefaultConfig.safeJsonString(root, "spider", ""))
        DesktopParseConfig.beans = parseParseBeans(root)
        val live = DesktopLiveParser.parse(root)
        inlineLiveGroups = live.groups
        inlineLiveEpg = live.defaultEpg
        inlineLiveUrl = resolveLiveUrl(live.url)
        liveGroups = inlineLiveGroups
        defaultEpg = inlineLiveEpg
        val parsed = ConfigParser.parseSites(root)
        sites = parsed
        return parsed
    }

    /** `spider` 支持 `./spider.jar` 这类相对地址；`;md5;` 后缀保留给加载器校验。 */
    private fun resolveSpider(raw: String): String {
        if (raw.isBlank()) return ""
        val parts = raw.split(";md5;", limit = 2)
        val path = parts[0]
        val suffix = if (parts.size > 1) ";md5;" + parts[1] else ""
        val resolved = when {
            path.startsWith("http", true) || path.startsWith("clan", true) || path.startsWith("file:", true) -> path
            resolvedUrl.startsWith("http", true) -> UriUtils.resolve(resolvedUrl, path)
            else -> File(File(resolvedUrl).parentFile, path.removePrefix("./")).absolutePath
        }
        return resolved + suffix
    }

    /** 配置顶层 `parses`：网页解析线路（type 0/1/2/3/4）。 */
    private fun parseParseBeans(root: JsonObject?): List<DesktopParseBean> {
        val array = root?.get("parses")?.takeIf { it.isJsonArray }?.asJsonArray
            ?: return emptyList()
        val beans = ArrayList<DesktopParseBean>()
        for (element in array) {
            if (!element.isJsonObject) continue
            val obj = element.asJsonObject
            val url = DefaultConfig.safeJsonString(obj, "url", "").trim()
            if (url.isEmpty()) continue
            beans.add(
                DesktopParseBean(
                    name = DefaultConfig.safeJsonString(obj, "name", "").trim(),
                    url = url,
                    ext = obj.get("ext")?.takeIf { it.isJsonObject }?.asJsonObject?.toString().orEmpty(),
                    type = DefaultConfig.safeJsonInt(obj, "type", 0),
                ),
            )
        }
        return beans
    }

    /** `lives.url` 同样支持相对地址（相对当前配置地址）。 */
    private fun resolveLiveUrl(raw: String): String {
        val path = raw.trim()
        if (path.isEmpty()) return ""
        return when {
            path.startsWith("http", true) || path.startsWith("file:", true) -> path
            resolvedUrl.startsWith("http", true) -> UriUtils.resolve(resolvedUrl, path)
            resolvedUrl.isNotEmpty() -> File(File(resolvedUrl).parentFile, path.removePrefix("./")).absolutePath
            else -> path
        }
    }

    /**
     * 解析并刷新直播源：
     * 1. 独立直播源（`live_api_url`）优先；没有则用点播配置的 `lives.url`；
     * 2. 都没有时直接用点播配置内联的 `lives`；
     * 3. 远程源支持磁盘缓存，失败时退回缓存/内联数据，不阻断点播。
     */
    private suspend fun refreshLive(useCache: Boolean) {
        val source = liveSourceUrl()
        if (source.isBlank()) {
            liveGroups = inlineLiveGroups
            defaultEpg = inlineLiveEpg
            return
        }
        if (useCache) {
            readLiveCache(source)?.let { parsed ->
                liveGroups = parsed.groups
                defaultEpg = parsed.defaultEpg.ifEmpty { inlineLiveEpg }
                return
            }
        }
        try {
            val text = if (source.startsWith("http", true)) {
                ConfigFetcher.fetchText(source)
            } else {
                File(source).readText()
            }
            val parsed = DesktopLiveListParser.parse(text)
            if (parsed.groups.isEmpty() && inlineLiveGroups.isNotEmpty()) {
                liveGroups = inlineLiveGroups
                defaultEpg = inlineLiveEpg
            } else {
                liveGroups = parsed.groups
                defaultEpg = parsed.defaultEpg.ifEmpty { inlineLiveEpg }
                if (source.startsWith("http", true)) writeLiveCache(source, text)
            }
            AppLog.i("echo-desktop live ok: " + liveGroups.size + " groups from " + source)
        } catch (t: Throwable) {
            AppLog.e("echo-desktop live load failed: " + t.message)
            readLiveCache(source)?.let { parsed ->
                liveGroups = parsed.groups
                defaultEpg = parsed.defaultEpg.ifEmpty { inlineLiveEpg }
            } ?: run {
                liveGroups = inlineLiveGroups
                defaultEpg = inlineLiveEpg
            }
        }
    }

    private fun readLiveCache(source: String): DesktopLiveListParser.Parsed? {
        if (!liveCacheFile.isFile || !liveCacheStampFile.isFile) return null
        val stamp = runCatching { liveCacheStampFile.readText().trim() }.getOrNull() ?: return null
        if (stamp != source) return null
        val text = runCatching { liveCacheFile.readText() }.getOrNull() ?: return null
        if (text.isBlank()) return null
        return runCatching { DesktopLiveListParser.parse(text) }.getOrNull()
    }

    private fun writeLiveCache(source: String, text: String) {
        runCatching {
            dataDir.mkdirs()
            liveCacheFile.writeText(text)
            liveCacheStampFile.writeText(source)
        }.onFailure { AppLog.e("echo-desktop live cache write failed: " + it.message) }
    }

    // ------------------------------------------------------------------
    // 磁盘缓存：一份原文 + 一份来源 url，url 变了就当未命中
    // ------------------------------------------------------------------

    /**
     * 上游桌面版把「最近一次成功的配置原文 + 对应 url」也写在同一份 `kv.properties` 里
     * （`desktop_vod_config_json` / `desktop_vod_config_label`）。复刻版直接复用这份快照：
     * 既能省一次网络请求，也保证与上游看到的站点列表完全一致。
     */
    private fun readUpstreamCache(apiUrl: String): List<SourceBean>? {
        val label = runCatching { KV.get<String>(KEY_UPSTREAM_LABEL, "") }.getOrNull().orEmpty()
        if (label.isNotEmpty() && label != apiUrl) return null
        val raw = runCatching { KV.get<String>(KEY_UPSTREAM_JSON, "") }.getOrNull().orEmpty()
        if (raw.isBlank()) return null
        return runCatching { parse(apiUrl, raw) }.getOrElse {
            AppLog.e("echo-desktop upstream cache parse failed: " + it.message)
            null
        }
    }

    private fun readCache(apiUrl: String): List<SourceBean>? {
        if (!cacheFile.isFile || !cacheStampFile.isFile) return null
        val stamp = runCatching { cacheStampFile.readText().trim() }.getOrNull() ?: return null
        if (stamp != apiUrl) return null
        val text = runCatching { cacheFile.readText() }.getOrNull() ?: return null
        if (text.isBlank()) return null
        return runCatching { parse(apiUrl, text) }.getOrElse {
            AppLog.e("echo-desktop cache parse failed: " + it.message)
            null
        }
    }

    private fun writeCache(apiUrl: String, text: String) {
        runCatching {
            dataDir.mkdirs()
            cacheFile.writeText(text)
            cacheStampFile.writeText(apiUrl)
        }.onFailure { AppLog.e("echo-desktop cache write failed: " + it.message) }
    }

    private companion object {
        const val KEY_UPSTREAM_JSON = "desktop_vod_config_json"
        const val KEY_UPSTREAM_LABEL = "desktop_vod_config_label"
    }
}
