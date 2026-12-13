package com.github.avbox.desktop.data

import com.github.avbox.osc.api.ConfigFetcher
import com.github.avbox.osc.api.ConfigParser
import com.github.avbox.osc.bean.LiveChannelGroup
import com.github.avbox.osc.bean.SourceBean
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.DefaultConfig
import com.github.avbox.osc.util.KV
import com.github.avbox.osc.util.KVKeys
import com.github.avbox.osc.util.SiteManageRules
import com.github.avbox.osc.util.UriUtils
import com.github.avbox.desktop.jarhost.DesktopJarHost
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

    /**
     * 点播配置里 `lives` **数组**形式的「直播源定义」（如 `[{name,type,url,epg}]`）。
     * 与内联频道分组不同，这类元素要靠 [refreshLive] 去远程拉 m3u/txt 才能变成频道。
     */
    private var inlineLiveSources: List<DesktopLiveParser.LiveSource> = emptyList()

    /** 配置中心源（`csp_Config`）：不参与源列表/搜索，桌面端由原生页面接管。 */
    private var configCenterSource: SourceBean? = null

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

    /** 配置内联的「直播源定义」列表（`lives` 数组形态，如 Guovin 的 result.m3u）。 */
    fun liveSources(): List<DesktopLiveParser.LiveSource> = inlineLiveSources

    /** 当前选中的内联直播源下标（KV `live_group_index`，与手机端同一把钥匙）。 */
    val liveSourceIndex: Int
        get() {
            val raw = runCatching { KV.get(KVKeys.LIVE_GROUP_INDEX, 0) }.getOrDefault(0)
            if (inlineLiveSources.isEmpty()) return 0
            return raw.coerceIn(0, inlineLiveSources.size - 1)
        }

    /** 当前生效的内联直播源；下标越界时退回第一个。 */
    fun activeLiveSource(): DesktopLiveParser.LiveSource? =
        inlineLiveSources.getOrNull(liveSourceIndex) ?: inlineLiveSources.firstOrNull()

    /** 切换内联直播源（配置里 `lives` 有多个条目时用），并清掉直播缓存。 */
    fun switchLiveSource(index: Int) {
        if (index < 0 || index >= inlineLiveSources.size) return
        if (index == liveSourceIndex) return
        KV.put(KVKeys.LIVE_GROUP_INDEX, index)
        runCatching { liveCacheFile.delete() }
        runCatching { liveCacheStampFile.delete() }
    }

    /** 实际生效的远程直播列表地址：独立直播源 > `lives.url` 对象 > `lives` 数组里的当前源。 */
    fun liveSourceUrl(): String =
        liveApiUrl.ifEmpty { inlineLiveUrl.ifEmpty { activeLiveSource()?.url.orEmpty() } }

    /** 切换独立直播源；传空串表示回到点播配置内联的 `lives`。 */
    fun switchLiveTo(url: String) {
        KV.put(KVKeys.LIVE_API_URL, url.trim())
        runCatching { liveCacheFile.delete() }
        runCatching { liveCacheStampFile.delete() }
        if (url.isBlank()) {
            // 回到点播配置里的直播：内联分组直接可用；数组形态要等 loadLive 去拉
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
        // 「配置 • 中心」不是点播源：抽屉里保留，但绝不能成为首页默认源
        val channels = sites.filterNot { isConfigCenterSource(it) }
        if (channels.isEmpty()) return null
        // 站点管理（排序 / 隐藏 / 密码保护）叠加在配置自身的 hide 之上；
        // 全部被隐藏/保护时回退到完整列表，避免首页直接空白。
        val visible = SiteManageRules.apply(channels, apiUrl)
        val pool = visible.ifEmpty { channels }
        val remembered = rememberedSourceKey()
        if (remembered.isNotEmpty()) {
            pool.firstOrNull { it.key == remembered && !it.isHidden() }?.let { return it }
        }
        return pool.firstOrNull { it.isIndexSource && !it.isHidden() }
            ?: pool.firstOrNull { !it.isHidden() }
            ?: pool.first()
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

    fun searchableSites(): List<SourceBean> =
        SiteManageRules.apply(sites.filter { it.isSearchable() && !it.isHidden() }, apiUrl)

    /** 切换配置地址：写入 KV（`api_url`），并清掉内存/磁盘缓存。 */
    fun switchTo(url: String) {
        KV.put(KVKeys.API_URL, url)
        // 换订阅配置后旧的站点 key 没有意义（往往会在新配置里撞到同名源），回到新配置的首页源。
        rememberSource(null)
        sites = emptyList()
        configCenterSource = null
        liveGroups = emptyList()
        defaultEpg = ""
        inlineLiveGroups = emptyList()
        inlineLiveEpg = ""
        inlineLiveUrl = ""
        inlineLiveSources = emptyList()
        // 新配置的 lives 数组跟旧的下标未必对得上，重置到第一个源
        KV.put(KVKeys.LIVE_GROUP_INDEX, 0)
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
        // 顶层 spider.jar 是全局兜底（py 源也靠它跑 /proxy?do=appdanmu 这类 jar 原生能力），
        // 对齐手机端 JarLoader 预置 MAIN_KEY 的做法。
        com.github.avbox.desktop.jarhost.DesktopJarHost.setGlobalJar(spiderJar)
        DesktopParseConfig.beans = parseParseBeans(root)
        // 顶层 flags[]：VIP 平台线路名单，play 时当 vipFlags 传给站点脚本（对齐手机端 ApiConfig）
        DesktopVipFlags.flags = DefaultConfig.safeJsonStringList(root, "flags")
        AppLog.i("echo-desktop vip flags: " + DesktopVipFlags.flags.size)
        val live = DesktopLiveParser.parse(root)
        inlineLiveGroups = live.groups
        inlineLiveEpg = live.defaultEpg
        inlineLiveUrl = resolveLiveUrl(live.url)
        // 数组形态的直播源（`{name,type,url}`）同样要补成绝对地址
        inlineLiveSources = live.sources.map { it.copy(url = resolveLiveSourceUrl(it)) }
        liveGroups = inlineLiveGroups
        defaultEpg = inlineLiveEpg
        val all = ConfigParser.parseSites(root)
        // 「配置 • 中心」（csp_Config）保留在源列表里（用户要从源抽屉点进去），
        // 只是它的 jar 详情链路是 Android 弹窗，桌面端由原生配置页接管（见 [configCenterSite]）。
        configCenterSource = all.firstOrNull { isConfigCenterSource(it) }
        sites = all
        return all
    }

    /**
     * 「配置 • 中心」（jar 里的 `csp_Config`）对应的源。
     *
     * 桌面端不调它的 `detailContent`（Android 弹窗），而是用 [DesktopJarConfigCenter] 直接读
     * `homeContent` / `categoryContent` 的分类与设置项，再把点击行为原生化。
     */
    fun configCenterSite(): SourceBean? = configCenterSource

    /** 是否是订阅里的「配置 • 中心」源。 */
    fun isConfigCenterSource(site: SourceBean): Boolean =
        site.api.orEmpty().substringBefore(';').substringBefore('?').trim()
            .equals("csp_Config", ignoreCase = true)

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
     * 数组形态直播源的 `url`：type=3 是 api 名（`csp_Xxx`），只有写死的相对路径
     * （`./py/live.py`）才需要补成绝对地址，否则会被误拼成 `http://host/csp_Xxx`。
     */
    private fun resolveLiveSourceUrl(source: DesktopLiveParser.LiveSource): String {
        val raw = source.url
        if (source.type == 3 && !raw.startsWith("./") && !raw.startsWith("../")) return raw
        return resolveLiveUrl(raw)
    }

    /**
     * 解析并刷新直播源：
     * 1. 独立直播源（`live_api_url`）优先；没有则用点播配置的 `lives.url`；
     * 2. 再退到 `lives` 数组里的「直播源定义」（`{name,type,url,epg}`，需要远程拉 m3u/txt）；
     * 3. 都没有时直接用点播配置内联的 `lives` 频道分组；
     * 4. 远程源支持磁盘缓存，失败时退回缓存/内联数据，不阻断点播。
     */
    private suspend fun refreshLive(useCache: Boolean) {
        val source = liveSourceUrl()
        if (source.isBlank()) {
            liveGroups = inlineLiveGroups
            defaultEpg = inlineLiveEpg
            return
        }
        // 只有真正在用「配置内联的直播源定义」时，才带它的 epg/ua/header
        val inline = liveApiUrl.isEmpty() && inlineLiveUrl.isEmpty()
        val defined = if (inline) activeLiveSource() else null
        val sourceEpg = defined?.epg.orEmpty()
        if (defined != null && defined.type != 0) {
            if (defined.type == 3) {
                // 直播 spider：jar / py 的 `liveContent(url)`，返回结构与手机端 `loadLives` 一致
                if (refreshSpiderLive(defined, useCache)) return
                AppLog.e("echo-desktop live spider failed, fallback inline: " + defined.name)
            } else {
                AppLog.e("echo-desktop live unsupported type=" + defined.type + " source=" + defined.name)
            }
            liveGroups = inlineLiveGroups
            defaultEpg = inlineLiveEpg
            return
        }
        if (useCache) {
            readLiveCache(source)?.let { parsed ->
                liveGroups = parsed.groups
                defaultEpg = parsed.defaultEpg.ifEmpty { sourceEpg }.ifEmpty { inlineLiveEpg }
                return
            }
        }
        try {
            val text = if (source.startsWith("http", true)) {
                ConfigFetcher.fetchText(
                    source,
                    defined?.ua?.takeIf { it.isNotEmpty() } ?: ConfigFetcher.DEFAULT_UA,
                    liveHeaders(defined),
                )
            } else {
                File(source).readText()
            }
            val parsed = DesktopLiveListParser.parse(text)
            if (parsed.groups.isEmpty() && inlineLiveGroups.isNotEmpty()) {
                liveGroups = inlineLiveGroups
                defaultEpg = inlineLiveEpg
            } else {
                liveGroups = parsed.groups
                defaultEpg = parsed.defaultEpg.ifEmpty { sourceEpg }.ifEmpty { inlineLiveEpg }
                if (source.startsWith("http", true)) writeLiveCache(source, text)
            }
            AppLog.i(
                "echo-desktop live ok: " + liveGroups.size + " groups / " +
                    liveGroups.sumOf { it.liveChannels?.size ?: 0 } + " channels from " + source,
            )
        } catch (t: Throwable) {
            AppLog.e("echo-desktop live load failed: " + t.message)
            readLiveCache(source)?.let { parsed ->
                liveGroups = parsed.groups
                defaultEpg = parsed.defaultEpg.ifEmpty { sourceEpg }.ifEmpty { inlineLiveEpg }
            } ?: run {
                liveGroups = inlineLiveGroups
                defaultEpg = inlineLiveEpg
            }
        }
    }

    /**
     * type=3 直播源：交给 spider 的 `liveContent(url)` 取频道。
     *
     * 返回体与手机端 `ApiConfig.loadLives` 完全同一份契约
     * （`[{group, channels:[{name, urls, logo, epg, ua, header…}]}]`），
     * 因此直接复用 [DesktopLiveListParser] 的 JSON 分支，不另写一套映射。
     */
    private suspend fun refreshSpiderLive(
        defined: DesktopLiveParser.LiveSource,
        useCache: Boolean,
    ): Boolean = withContext(Dispatchers.IO) {
        val source = defined.url
        if (useCache) {
            readLiveCache(source)?.takeIf { it.groups.isNotEmpty() }?.let { parsed ->
                liveGroups = parsed.groups
                defaultEpg = parsed.defaultEpg.ifEmpty { defined.epg }.ifEmpty { inlineLiveEpg }
                return@withContext true
            }
        }
        val body = runCatching { spiderLiveBody(defined) }
            .onFailure { AppLog.e("echo-desktop live spider error: " + it.message) }
            .getOrNull()
        if (body.isNullOrBlank()) {
            AppLog.e("echo-desktop live spider empty: " + defined.name + " " + source)
            return@withContext false
        }
        val parsed = DesktopLiveListParser.parse(body)
        if (parsed.groups.isEmpty()) {
            AppLog.e("echo-desktop live spider no groups: " + defined.name + " len=" + body.length)
            return@withContext false
        }
        liveGroups = parsed.groups
        defaultEpg = parsed.defaultEpg.ifEmpty { defined.epg }.ifEmpty { inlineLiveEpg }
        writeLiveCache(source, body)
        AppLog.i(
            "echo-desktop live spider ok: " + liveGroups.size + " groups / " +
                liveGroups.sumOf { it.liveChannels?.size ?: 0 } + " channels from " + defined.name,
        )
        true
    }

    /** 直播源的 spider 实例：`.py` 走 python 桥，其余走动态 jar 的 `liveContent`。 */
    private fun spiderLiveBody(defined: DesktopLiveParser.LiveSource): String? {
        val api = defined.url
        val bean = SourceBean().apply {
            key = "live:" + defined.name
            name = defined.name
            this.api = api
            type = 3
            ext = defined.ext
        }
        if (api.endsWith(".py", true) || api.contains(".py?", true)) {
            return DesktopPyBridge.get()?.get(bean)?.live(api)
        }
        if (api.endsWith(".js", true)) return null
        val loader = DesktopJarHost.shared { resolvedUrl }
        if (!loader.supports(bean, spiderJar)) {
            AppLog.e("echo-desktop live spider unsupported: " + defined.name + " api=" + api)
            return null
        }
        return loader.getSpider(bean, spiderJar).liveContent(api)
    }

    /** 直播源定义里的 referer / header（已按 HeaderGuard 过滤），用于拉列表时带上。 */
    private fun liveHeaders(source: DesktopLiveParser.LiveSource?): Map<String, String> {
        if (source == null) return emptyMap()
        val headers = LinkedHashMap<String, String>()
        if (source.referer.isNotEmpty()) headers["Referer"] = source.referer
        for ((key, value) in source.header) {
            if (key.equals("User-Agent", true)) continue
            headers.putIfAbsent(key, value)
        }
        return headers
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
