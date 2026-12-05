package com.github.avbox.desktop.data

import com.github.avbox.osc.api.ConfigFetcher
import com.github.avbox.osc.api.ConfigParser
import com.github.avbox.osc.bean.SourceBean
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.DefaultConfig
import com.github.avbox.osc.util.KV
import com.github.avbox.osc.util.KVKeys
import com.github.avbox.osc.util.UriUtils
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
class DesktopConfigRepository(private val dataDir: File) {

    private val cacheFile: File = File(dataDir, "config_cache.json")
    private val cacheStampFile: File = File(dataDir, "config_cache.url")

    private var sites: List<SourceBean> = emptyList()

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

    fun find(key: String?): SourceBean? =
        if (key.isNullOrEmpty()) null else sites.firstOrNull { it.key == key }

    /**
     * 首页源：优先 `indexs == 1`（配置里显式指定的首页源），否则取第一个非隐藏源。
     * 与手机端 `ApiConfig.homeSourceBean()` 的选择顺序保持一致。
     */
    fun homeSource(): SourceBean? {
        if (sites.isEmpty()) return null
        return sites.firstOrNull { it.isIndexSource && !it.isHidden() }
            ?: sites.firstOrNull { !it.isHidden() }
            ?: sites.first()
    }

    fun searchableSites(): List<SourceBean> = sites.filter { it.isSearchable() && !it.isHidden() }

    /** 切换配置地址：写入 KV（`api_url`），并清掉内存/磁盘缓存。 */
    fun switchTo(url: String) {
        KV.put(KVKeys.API_URL, url)
        sites = emptyList()
        resolvedUrl = ""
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
                        AppLog.i("echo-desktop config upstream cache hit: " + cached.size + " sites")
                        return@withContext Result.success(cached)
                    }
                    readCache(apiUrl)?.let { cached ->
                        sites = cached
                        lastLoadMillis = System.currentTimeMillis() - startedAt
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
                AppLog.i("echo-desktop config ok: " + parsed.size + " sites, " + lastLoadMillis + " ms")
                Result.success(parsed)
            } catch (t: Throwable) {
                AppLog.e("echo-desktop config load failed: " + t.message)
                // 网络不通时退到上游桌面版写在同一份 kv.properties 里的配置快照
                readUpstreamCache(apiUrl)?.let { cached ->
                    sites = cached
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
        lastLoadBytes = text.toByteArray(Charsets.UTF_8).size
        val root = JsonParser.parseString(ConfigParser.trimJsonObject(text)).asJsonObject
        spiderJar = resolveSpider(DefaultConfig.safeJsonString(root, "spider", ""))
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
