package com.github.avbox.desktop.danmaku

import com.github.avbox.osc.bean.DanmuSearchResult
import com.github.avbox.osc.net.HttpClients
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.DanmuSettingsState
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request

/** 一条弹幕：mode 1/2/3 滚动，4 底部固定，5 顶部固定。 */
data class DanmuItem(
    val timeMs: Long,
    val mode: Int,
    val color: Int,
    val size: Float,
    val text: String,
)

/**
 * 桌面端弹幕数据：优先用站点 play 接口直接返回的 danmaku 地址；
 * 没有时按手机版逻辑走内置弹幕 API（也支持设置里填的自定义 API，接口同 /api/v2 规范）。
 */
object DesktopDanmaku {

    private const val BUILTIN_API = "https://danmuapi-lilac-tau.vercel.app/87654321"

    private const val CACHE_MAX = 12

    /** 弹幕接口请求次数与退避基数（内含限流 429，见 [httpText]）。 */
    private const val HTTP_ATTEMPTS = 3
    private const val HTTP_BACKOFF_MS = 600L

    /** 最近解析过的弹幕：换集往返、重开同一集不再重复请求接口。 */
    private val cache = object : LinkedHashMap<String, List<DanmuItem>>(16, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, List<DanmuItem>>?,
        ): Boolean = size > CACHE_MAX
    }

    /**
     * 解析一集的弹幕。阻塞 IO 已切到 [Dispatchers.IO]，调用方直接在 LaunchedEffect 里调用即可。
     *
     * @param inline 站点 play 返回的 danmaku 字段（URL / XML / JSON），可为空
     * @param title 片名（自动搜索用）
     * @param episode 集名（如「第01集」，自动搜索用）
     * @param jarProxy 本地 `/proxy?do=appdanmu…` 的处理器（同进程调 spider.jar），
     *   为空时这类内联弹幕会被当成普通 URL 去请求（端口是 -1，必然失败）。
     */
    suspend fun resolve(
        inline: String?,
        title: String,
        episode: String,
        /** 站点 play 返回的请求头：部分源的弹幕地址需要同样的 UA / Referer。 */
        headers: Map<String, String> = emptyMap(),
        /** 手动「重新加载」时跳缓存，其余情况命中缓存直接返回。 */
        forceRefresh: Boolean = false,
        jarProxy: ((Map<String, String>) -> String?)? = null,
    ): List<DanmuItem> = withContext(Dispatchers.IO) {
        val config = DanmuSettingsState.config
        // jar 的「线路自带弹幕」靠 5266 上的 pvideo（只有 Android/Linux ELF，Windows 没有），
        // 由 DesktopDanmuServer 顶上，这里保证它已经起来——否则 jar 只能返回空。
        DesktopDanmuServer.ensure()
        // 站点的内联弹幕地址普遍是 `http://127.0.0.1:9978/proxy?do=appdanmu…`，
        // 缓存键保持用原始串（同一次播放不变），不用把标题清洗结果塞进去。
        val cacheKey = cacheKey(inline, title, episode)
        if (!forceRefresh) {
            synchronized(cache) { cache[cacheKey] }?.let { return@withContext it }
        }
        val fetched = runCatching { fetchInline(inline, headers, jarProxy) }.getOrElse {
            AppLog.e("desktop-danmaku inline error: " + it.message)
            InlineFetch()
        }
        val inlineItems = fetched.raw?.let { raw ->
            runCatching { parse(raw) }.getOrElse {
                AppLog.e("desktop-danmaku parse error: " + it.message)
                emptyList()
            }
        } ?: emptyList()
        if (inlineItems.isNotEmpty()) {
            synchronized(cache) { cache[cacheKey] = inlineItems }
            return@withContext inlineItems
        }
        if (!config.autoSearch) return@withContext emptyList()

        // 站点在 `do=appdanmu` 里已经把剧名和集号清好了（vodName/vodIndex），优先用它：
        // 比从播放页标题 / 剧集文件名反推更准。jar 那条路在 Windows 上必然返回空，参数别浪费。
        val queryTitle = fetched.hintName?.takeIf { it.isNotBlank() }?.let { searchTitle(it) }
            ?: searchTitle(title)
        val queryEpisode = fetched.hintIndex?.takeIf { it > 0 }?.let { "第" + it + "集" } ?: episode
        val comment = runCatching { searchComment(apiBase(), queryTitle, queryEpisode) }.getOrElse {
            AppLog.e("desktop-danmaku search error: " + it.message)
            null
        } ?: return@withContext emptyList()
        val items = runCatching { parse(comment) }.getOrElse {
            AppLog.e("desktop-danmaku parse error: " + it.message)
            emptyList()
        }
        if (items.isNotEmpty()) synchronized(cache) { cache[cacheKey] = items }
        items
    }

    private fun cacheKey(inline: String?, title: String, episode: String): String {
        val value = inline?.trim().orEmpty()
        return if (value.isNotEmpty()) {
            "inline|" + value
        } else {
            "search|$title|$episode|" + DanmuSettingsState.config.api.trim()
        }
    }

    /**
     * 手动搜索在线弹幕：按关键词查剧集列表，返回可点击的候选（name 展示名，url 弹幕地址）。
     * 接口与自动搜索一致（自定义 API 或内置 /api/v2）。
     */
    suspend fun searchOnline(keyword: String, episode: String): List<DanmuSearchResult> =
        withContext(Dispatchers.IO) {
            val config = DanmuSettingsState.config
            val base = config.api.trim().trimEnd('/').ifBlank { BUILTIN_API }
            val query = searchTitle(keyword)
            val name = URLEncoder.encode(query, "UTF-8")
            val number = episodeOf(episode)
            val url = base + "/api/v2/search/episodes?anime=" + name + if (number != null) "&episode=" + number else ""
            val body = httpText(url) ?: return@withContext emptyList()
            AppLog.i("desktop-danmaku search keyword=" + query + " episode=" + number + " len=" + body.length)
            val root = runCatching { JsonParser.parseString(body) }.getOrNull()
                ?: return@withContext emptyList()
            val episodes = ArrayList<JsonObject>()
            collectEpisodes(root, episodes)
            val out = LinkedHashMap<String, DanmuSearchResult>()
            for (obj in episodes) {
                val id = obj.str("episodeId") ?: obj.str("id") ?: continue
                if (id.isBlank() || out.containsKey(id)) continue
                val title = titleOf(obj).ifBlank {
                    episodeNumber(obj)?.let { "第${it}集" } ?: "剧集 $id"
                }
                out[id] = DanmuSearchResult(
                    title,
                    base + "/api/v2/comment/" + id + "?format=json",
                    false,
                )
            }
            AppLog.i("desktop-danmaku search keyword=" + query + " results=" + out.size)
            out.values.toList()
        }

    /** 拉取手动选择的候选弹幕并解析。 */
    suspend fun loadSearchResult(result: DanmuSearchResult): List<DanmuItem> =
        withContext(Dispatchers.IO) {
            val key = "result|" + result.url
            synchronized(cache) { cache[key] }?.let { return@withContext it }
            val raw = httpText(result.url)
            if (raw == null) {
                AppLog.e("desktop-danmaku load result failed url=" + result.url)
                return@withContext emptyList()
            }
            val items = parse(raw)
            if (items.isNotEmpty()) synchronized(cache) { cache[key] = items }
            items
        }

    /**
     * 取站点内联弹幕。
     *
     * 除原始内容外，`do=appdanmu` 这类地址还会带回站点已清好的检索参数
     * （`vodName` / `vodIndex`）：jar 那条路在 Windows 上必然空（缺 pvideo），
     * 有这两个参数就不用再拿播放页标题去猜。
     */
    private data class InlineFetch(
        val raw: String? = null,
        val hintName: String? = null,
        val hintIndex: Int? = null,
    )

    private fun fetchInline(
        inline: String?,
        headers: Map<String, String>,
        jarProxy: ((Map<String, String>) -> String?)? = null,
    ): InlineFetch {
        val value = inline?.trim().orEmpty()
        if (value.isEmpty()) return InlineFetch()
        if (value.startsWith("<") || value.startsWith("{") || value.startsWith("[")) return InlineFetch(raw = value)
        // 本地代理地址：`http://127.0.0.1:9978/proxy?do=appdanmu…`（网盘/部分源端口直接是 -1）。
        // 这类请求必须同进程交给 spider.jar，走 HTTP 会先卡在端口上（Invalid URL port: "-1"）。
        localProxyParams(value)?.let { params ->
            if (isDanmakuAction(params["do"])) {
                val text = jarProxy?.invoke(params)
                AppLog.i(
                    "desktop-danmaku inline proxy do=" + params["do"] +
                        " len=" + (text?.length ?: -1) +
                        " body=" + text.orEmpty().take(160).replace('\n', ' '),
                )
                return InlineFetch(
                    raw = text?.takeIf { it.isNotBlank() },
                    hintName = params["vodName"]?.trim()?.takeIf { it.isNotEmpty() },
                    hintIndex = params["vodIndex"]?.trim()?.toIntOrNull(),
                )
            }
        }
        if (value.startsWith("http", ignoreCase = true)) return InlineFetch(raw = httpText(value, headers))
        return InlineFetch()
    }

    /** `do=appdanmu|danmaku|danmu` 由 spider.jar 的 Proxy 分发（手机端 ProxyEntry 同规则）。 */
    private fun isDanmakuAction(action: String?): Boolean =
        action.equals("appdanmu", true) || action.equals("danmaku", true) || action.equals("danmu", true)

    /**
     * 把指向本机的 `/proxy?…` 地址解析成参数表；非本机/非 proxy 路径返回 null。
     * 不用 `URI`：端口可能是 `-1`，`java.net.URI` 会直接抛异常。
     */
    private fun localProxyParams(url: String): Map<String, String>? {
        val lower = url.lowercase()
        val local = lower.startsWith("http://127.0.0.1:") || lower.startsWith("http://localhost:")
        if (!local) return null
        val pathStart = url.indexOf('/', "http://".length).takeIf { it > 0 } ?: return null
        val path = url.substring(pathStart).substringBefore('?')
        if (!path.startsWith("/proxy")) return null
        val query = url.substringAfter('?', "")
        if (query.isEmpty()) return null
        val out = LinkedHashMap<String, String>()
        query.split('&').forEach { pair ->
            if (pair.isEmpty()) return@forEach
            val key = pair.substringBefore('=', "").let { decode(it) }
            val value = pair.substringAfter('=', "").let { decode(it) }
            if (key.isNotEmpty()) out[key] = value
        }
        return out
    }

    private fun decode(text: String): String =
        runCatching { java.net.URLDecoder.decode(text, "UTF-8") }.getOrDefault(text)

    /**
     * 弹幕接口的检索关键词：站点给的往往不是剧名，而是「剧名·文件名」或纯文件名
     * （例如 `光阴之外·[G 光！阴]08.mp4[2.33GB]`）。这里剥掉扩展名、体积、方括号标签，
     * 以及 `·` 后面那段形似文件名的部分，只留剧名。
     *
     * 注意 `【】` 不能当标签整段删：中文资源名里 `【光阴之外】` 括号内就是剧名本身。
     */
    internal fun searchTitle(raw: String): String {
        var text = raw.trim()
        val sep = text.lastIndexOf('·')
        if (sep > 0 && looksLikeFileName(text.substring(sep + 1))) {
            text = text.substring(0, sep)
        }
        if (looksLikeFileName(text)) {
            // 文件名形态：去扩展名 → 去 [..] 发布组标签 → 去结尾集号
            text = text.replace(VIDEO_EXT, "")
            text = text.replace(ASCII_BRACKETS, " ")
            text = text.replace(FILE_SIZE, " ")
            text = text.replace(TRAILING_EPISODE, " ")
        }
        text = text.replace(BRACKET_CHARS, " ")
        text = text.replace(WHITESPACE, " ").trim()
        return text.ifBlank { raw.trim() }
    }

    private fun looksLikeFileName(text: String): Boolean =
        VIDEO_EXT.containsMatchIn(text) || FILE_SIZE.containsMatchIn(text) || TRAILING_EPISODE.containsMatchIn(text)

    private val VIDEO_EXT = Regex(
        """\.(mp4|mkv|avi|rmvb|wmv|flv|mov|ts|m2ts|webm|m4v|mpg|mpeg)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val FILE_SIZE = Regex("""\d+(\.\d+)?\s*(gb|mb|gib|mib|tb)\b""", RegexOption.IGNORE_CASE)
    private val ASCII_BRACKETS = Regex("""\[[^\]]{0,32}\]""")
    private val BRACKET_CHARS = Regex("""[\[\]【】()（）]""")
    private val WHITESPACE = Regex("""\s+""")
    private val TRAILING_EPISODE = Regex("""(?:^|\s)\d{1,4}\s*(?:[集话話期])?\s*$""")

    /** 集数：优先认「文件名里的集号」，避免 `[1080p]01.mp4` 把 1080 当集数。 */
    private fun episodeOf(text: String): Int? {
        EPISODE_IN_FILE.find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { if (it > 0) return it }
        EPISODE_CN.find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { if (it > 0) return it }
        return FIRST_NUMBER.find(text)?.value?.toIntOrNull()?.takeIf { it > 0 }
    }

    private val EPISODE_IN_FILE = Regex(
        """(\d{1,4})\s*\.(?:mp4|mkv|avi|rmvb|wmv|flv|mov|ts|m2ts|webm|m4v)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val EPISODE_CN = Regex("""第\s*(\d{1,4})\s*[集话話期]""")
    private val FIRST_NUMBER = Regex("""\d{1,4}""")

    /* ---------------------------------------------------------- 自动搜索 */

    /** 当前弹幕 API 根地址：设置里填的优先，空则用内置实例（与手机端同口径）。 */
    internal fun apiBase(): String {
        val config = DanmuSettingsState.config
        return config.api.trim().trimEnd('/').ifBlank { BUILTIN_API }
    }

    /**
     * 供 [DesktopDanmuServer]（5266）使用：按剧名 + 集号取 comment JSON。
     *
     * @param episode 空串表示「站点没给集号」，此时不按集过滤，由接口自己取最匹配的一集
     */
    internal fun searchCommentJson(title: String, episode: String): String? =
        searchComment(apiBase(), title, episode)

    /** 供 [DesktopDanmuServer] 使用：直取一个弹幕地址的文本。 */
    internal fun fetchText(url: String): String? = httpText(url)

    /**
     * 供 [DesktopDanmuServer] 使用：把弹幕 API 的 comment JSON 转成 B 站 XML。
     *
     * jar 的 `getDanmuFrom5266` 只检查返回里有没有 `<d` 和 `</d>`；
     * 而 `formatDanmuUrl2` 要求以 `<?xml` 开头才原样放行，所以声明必须带上。
     */
    internal fun commentToXml(json: String): String? {
        val root = runCatching { JsonParser.parseString(json) }.getOrNull() ?: return null
        val comments = (root.asObjectOrNull()?.get("comments") as? JsonArray) ?: return null
        if (comments.size() == 0) return null
        val sb = StringBuilder(comments.size() * 64)
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>")
        sb.append("<i><chatserver>chat.bilibili.com</chatserver><chatid>0</chatid>")
        sb.append("<mission>0</mission><maxlimit>0</maxlimit><source>k-v</source><danmaku>")
        for (element in comments) {
            val obj = element.asObjectOrNull() ?: continue
            val param = obj.str("p") ?: continue
            val text = obj.str("m") ?: obj.str("text") ?: continue
            if (text.isBlank()) continue
            sb.append("<d p=\"").append(escapeXml(param)).append("\">")
                .append(escapeXml(text)).append("</d>")
        }
        sb.append("</danmaku></i>")
        return sb.toString()
    }

    /** 供 [DesktopDanmuServer] 使用：`/api/v2/search/episodes` 的原始返回。 */
    internal fun searchEpisodesJson(keyword: String): String? =
        httpText(apiBase() + "/api/v2/search/episodes?anime=" + URLEncoder.encode(keyword, "UTF-8"))

    /**
     * 供 [DesktopDanmuServer] 使用：把集列表转成 jar `Danmaku(Map)` 期望的形状
     * `{"<平台>":[{"vod_name","platform","count"}]}`（它按平台遍历，再拼候选列表）。
     */
    internal fun episodesToPlatformJson(body: String): String = episodesToPlatformJson(body, apiBase())

    /** 与 [apiBase] 解耦的版本：测试不依赖弹幕设置状态。 */
    internal fun episodesToPlatformJson(body: String, base: String): String {
        val root = runCatching { JsonParser.parseString(body) }.getOrNull() ?: return "{}"
        val episodes = ArrayList<JsonObject>()
        collectEpisodes(root, episodes)
        val grouped = LinkedHashMap<String, JsonArray>()
        for (obj in episodes) {
            val id = obj.str("episodeId") ?: obj.str("id") ?: continue
            if (id.isBlank()) continue
            val title = titleOf(obj).ifBlank { "剧集 $id" }
            val platform = platformOf(title) ?: "danmu"
            val entry = JsonObject()
            entry.addProperty("vod_name", title)
            entry.addProperty("platform", platform)
            // Danmaku(Map) 会 Integer.parseInt(count)，必须是数字串
            entry.addProperty("count", "0")
            entry.addProperty("episodeId", id)
            entry.addProperty("url", base + "/api/v2/comment/" + id + "?format=json")
            grouped.getOrPut(platform) { JsonArray() }.add(entry)
        }
        val out = JsonObject()
        grouped.forEach { (key, value) -> out.add(key, value) }
        return out.toString()
    }

    /** 平台名：`【qq】 疯狂动物城2(2025)` → `qq`。 */
    private val PLATFORM_TAG = Regex("""[【\[]([^】\]]{1,12})[】\]]""")

    private fun platformOf(text: String?): String? =
        text?.let { PLATFORM_TAG.find(it)?.groupValues?.getOrNull(1) }?.trim()?.takeIf { it.isNotEmpty() }

    private fun escapeXml(text: String): String = text
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")

    private fun searchComment(base: String, title: String, episode: String): String? {
        val number = episodeOf(episode)
        val name = URLEncoder.encode(title, "UTF-8")
        val episodeQuery = if (number != null) "&episode=" + number else ""
        val listBody = httpText(base + "/api/v2/search/episodes?anime=" + name + episodeQuery)
        var id = listBody?.let { findEpisodeId(it, number) }
        if (id == null) {
            // 集列表查不到时退回 anime 搜索 → bangumi 详情
            val animeId = httpText(base + "/api/v2/search/anime?keyword=" + name)
                ?.let(::findAnimeId)
            if (animeId != null) {
                id = httpText(base + "/api/v2/bangumi/" + animeId)
                    ?.let { findEpisodeId(it, number) }
            }
        }
        if (id.isNullOrBlank()) {
            AppLog.i(
                "desktop-danmaku no match, keyword=" + title + ", episode=" + number +
                    ", raw=" + episode.take(80),
            )
            return null
        }
        AppLog.i("desktop-danmaku match keyword=" + title + " episode=" + number + " id=" + id)
        return httpText(base + "/api/v2/comment/" + id + "?format=json")
    }

    private fun findAnimeId(body: String): String? {
        val root = runCatching { JsonParser.parseString(body) }.getOrNull() ?: return null
        val arrays = listOf("animes", "anime", "data")
        for (key in arrays) {
            val array = (root.asObjectOrNull()?.get(key) as? JsonArray) ?: continue
            val first = array.firstOrNull { it.isJsonObject }?.asJsonObject ?: continue
            val id = first.str("animeId") ?: first.str("id")
            if (!id.isNullOrBlank()) return id
        }
        return null
    }

    private fun findEpisodeId(body: String, number: Int?): String? {
        val root = runCatching { JsonParser.parseString(body) }.getOrNull() ?: return null
        val episodes = ArrayList<JsonObject>()
        collectEpisodes(root, episodes)
        val candidates = episodes.filter { !it.str("episodeId").isNullOrBlank() || !it.str("id").isNullOrBlank() }
        if (candidates.isEmpty()) return null
        val matched = if (number == null) {
            null
        } else {
            candidates.firstOrNull { episodeNumber(it) == number }
                ?: candidates.firstOrNull { extractNumber(titleOf(it)) == number }
        }
        val chosen = matched ?: candidates.first()
        return chosen.str("episodeId") ?: chosen.str("id")
    }

    private fun collectEpisodes(element: JsonElement, out: MutableList<JsonObject>) {
        when {
            element.isJsonArray -> element.asJsonArray.forEach { collectEpisodes(it, out) }
            element.isJsonObject -> {
                val obj = element.asJsonObject
                (obj.get("episodes") as? JsonArray)?.forEach {
                    if (it.isJsonObject) out.add(it.asJsonObject)
                }
                obj.entrySet().forEach { (key, value) ->
                    if (key != "episodes") collectEpisodes(value, out)
                }
            }
        }
    }

    private fun episodeNumber(obj: JsonObject): Int? {
        for (key in listOf("episodeNumber", "number", "sort")) {
            val value = extractNumber(obj.str(key) ?: "0")
            if (value > 0) return value
        }
        return null
    }

    private fun titleOf(obj: JsonObject): String =
        obj.str("episodeTitle") ?: obj.str("title") ?: obj.str("name") ?: ""

    private fun extractNumber(text: String): Int =
        Regex("\\d+").find(text)?.value?.toIntOrNull() ?: -1

    /* ---------------------------------------------------------- 解析 */

    /**
     * 解析原始弹幕。时间轴偏移与随机色由渲染层实时应用（设置改动立即生效），
     * 这里只保留原始时间与颜色。
     */
    private fun parse(raw: String): List<DanmuItem> {
        val text = raw.trim()
        if (text.isEmpty()) return emptyList()
        val items = if (text.startsWith("<")) parseXml(text) else parseJson(text)
        val out = items.sortedBy { it.timeMs }
        AppLog.i("desktop-danmaku loaded count=" + out.size)
        return out
    }

    /** 测试用：验证生成给 jar 的 XML 自身还能被解析回来。 */
    internal fun parseForTest(raw: String): List<DanmuItem> = parse(raw)

    private val xmlRegex = Regex(
        """<d\s+p=["']([^"']*)["'][^>]*>([\s\S]*?)</d>""",
        RegexOption.IGNORE_CASE,
    )

    private fun parseXml(xml: String): List<DanmuItem> {
        val out = ArrayList<DanmuItem>()
        xmlRegex.findAll(xml).forEach { match ->
            val param = match.groupValues[1]
            val content = decodeXml(match.groupValues[2])
            parseOne(param, content)?.let { out.add(it) }
        }
        return out
    }

    private fun parseJson(json: String): List<DanmuItem> {
        val root = runCatching { JsonParser.parseString(json) }.getOrNull() ?: return emptyList()
        val out = ArrayList<DanmuItem>()
        collectComments(root, out)
        return out
    }

    private fun collectComments(element: JsonElement, out: MutableList<DanmuItem>) {
        when {
            element.isJsonArray -> element.asJsonArray.forEach { collectComments(it, out) }
            element.isJsonObject -> {
                val obj = element.asJsonObject
                val param = obj.str("p")
                val text = obj.str("m") ?: obj.str("text")
                if (!param.isNullOrBlank() && !text.isNullOrBlank()) {
                    parseOne(param, text)?.let { out.add(it) }
                } else {
                    obj.entrySet().forEach { (key, value) ->
                        if (key != "p" && key != "m" && key != "text") collectComments(value, out)
                    }
                }
            }
        }
    }

    private fun parseOne(param: String, text: String): DanmuItem? {
        val content = text.trim()
        if (content.isEmpty()) return null
        val values = param.split(',')
        if (values.size < 4) return null
        val timeSec = values[0].toFloatOrNull() ?: return null
        val mode = values[1].toIntOrNull() ?: 1
        // 内置弹幕 API 的 p 是「时间,模式,颜色,来源标签」（如 0.00,1,16777215,[youku]）：
        // 颜色位解析失败时把 size 位当颜色，尺寸回落默认值（与手机端 normalizeDanmakuParam 一致）。
        val sizeRaw = values[2].trim()
        val colorRaw = values[3].trim()
        val size = sizeRaw.toFloatOrNull()?.takeIf { it in 1f..100f } ?: 25f
        val color = parseColorOrNull(colorRaw) ?: parseColorOrNull(sizeRaw) ?: 0xFFFFFFL
        val argb = (0xFF000000L or (color and 0xFFFFFFL)).toInt()
        return DanmuItem(
            timeMs = (timeSec * 1000f).toLong(),
            mode = mode,
            color = argb,
            size = size.coerceIn(12f, 64f),
            text = content,
        )
    }

    /** 解析颜色位；不是合法颜色（如来源标签 `[youku]`）时返回 null。 */
    private fun parseColorOrNull(raw: String): Long? {
        val text = raw.trim()
        return runCatching {
            when {
                text.startsWith("#") -> text.substring(1).toLong(16)
                text.startsWith("0x", true) -> text.substring(2).toLong(16)
                else -> text.toLong()
            }
        }.getOrNull()?.takeIf { it in 0..0xFFFFFF }
    }

    private fun decodeXml(text: String): String = text
        .replace("&amp;", "&")
        .replace("&quot;", "\"")
        .replace("&apos;", "'")
        .replace("&gt;", ">")
        .replace("&lt;", "<")
        .replace("&#39;", "'")

    /* ---------------------------------------------------------- HTTP */

    /**
     * 取弹幕文本。
     *
     * 内置弹幕 API 会限流（429）并且偶发「404 + count:0」的假空结果——实测同一个
     * episodeId 第一次 404、几秒后再请求就返回 8000+ 条。所以非 2xx 一律退避重试，
     * 别把一次限流当成「没有弹幕」。
     */
    private fun httpText(url: String, headers: Map<String, String> = emptyMap()): String? {
        val client = HttpClients.defaultClient ?: return null
        val builder = Request.Builder().url(url)
        headers.forEach { (key, value) ->
            if (key.isNotBlank() && value.isNotBlank()) builder.header(key, value)
        }
        val request = builder.get().build()
        var last = "no-attempt"
        for (attempt in 0 until HTTP_ATTEMPTS) {
            val response = runCatching {
                client.newCall(request).execute().use { it.code to it.body?.string() }
            }.getOrElse { t ->
                last = "error:" + (t.message ?: t.javaClass.simpleName)
                null
            }
            if (response == null) {
                sleepQuiet(HTTP_BACKOFF_MS * (attempt + 1))
                continue
            }
            val (code, body) = response
            last = "status:" + code
            if (code in 200..299 && !body.isNullOrBlank()) return body
            // 只有「重试有意义」的状态才退避重试：限流、服务端错误、接口偶发的假空 404。
            // 403/401/400 是硬失败（多半是防盗链/参数错），重试只会白等。
            if (code != 404 && code != 429 && code < 500) {
                AppLog.i("desktop-danmaku http " + code + " url=" + url.take(140))
                return null
            }
            sleepQuiet(HTTP_BACKOFF_MS * (attempt + 1))
        }
        AppLog.i("desktop-danmaku http give up " + last + " url=" + url.take(140))
        return null
    }

    private fun sleepQuiet(ms: Long) {
        runCatching { Thread.sleep(ms) }
    }

    private fun JsonElement.asObjectOrNull(): JsonObject? = takeIf { it.isJsonObject }?.asJsonObject

    private fun JsonObject.str(key: String): String? {
        val value = get(key) ?: return null
        return if (value.isJsonPrimitive) value.asString else null
    }
}
