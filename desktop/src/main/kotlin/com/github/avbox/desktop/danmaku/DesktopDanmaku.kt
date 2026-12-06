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
     */
    suspend fun resolve(
        inline: String?,
        title: String,
        episode: String,
        /** 站点 play 返回的请求头：部分源的弹幕地址需要同样的 UA / Referer。 */
        headers: Map<String, String> = emptyMap(),
        /** 手动「重新加载」时跳缓存，其余情况命中缓存直接返回。 */
        forceRefresh: Boolean = false,
    ): List<DanmuItem> = withContext(Dispatchers.IO) {
        val config = DanmuSettingsState.config
        val cacheKey = cacheKey(inline, title, episode)
        if (!forceRefresh) {
            synchronized(cache) { cache[cacheKey] }?.let { return@withContext it }
        }
        val inlineItems = runCatching {
            val raw = fetchInline(inline, headers) ?: return@runCatching emptyList()
            parse(raw)
        }.getOrElse {
            AppLog.e("desktop-danmaku inline error: " + it.message)
            emptyList()
        }
        if (inlineItems.isNotEmpty()) {
            synchronized(cache) { cache[cacheKey] = inlineItems }
            return@withContext inlineItems
        }
        if (!config.autoSearch) return@withContext emptyList()

        val base = config.api.trim().trimEnd('/').ifBlank { BUILTIN_API }
        val comment = runCatching { searchComment(base, title, episode) }.getOrElse {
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
            val name = URLEncoder.encode(keyword, "UTF-8")
            val number = Regex("\\d+").find(episode)?.value?.toIntOrNull()
            val url = base + "/api/v2/search/episodes?anime=" + name + if (number != null) "&episode=" + number else ""
            val body = httpText(url) ?: return@withContext emptyList()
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
            out.values.toList()
        }

    /** 拉取手动选择的候选弹幕并解析。 */
    suspend fun loadSearchResult(result: DanmuSearchResult): List<DanmuItem> =
        withContext(Dispatchers.IO) {
            val key = "result|" + result.url
            synchronized(cache) { cache[key] }?.let { return@withContext it }
            val raw = httpText(result.url) ?: return@withContext emptyList()
            val items = parse(raw)
            if (items.isNotEmpty()) synchronized(cache) { cache[key] = items }
            items
        }

    private fun fetchInline(inline: String?, headers: Map<String, String>): String? {
        val value = inline?.trim().orEmpty()
        if (value.isEmpty()) return null
        if (value.startsWith("<") || value.startsWith("{") || value.startsWith("[")) return value
        if (value.startsWith("http", ignoreCase = true)) return httpText(value, headers)
        return null
    }

    /* ---------------------------------------------------------- 自动搜索 */

    private fun searchComment(base: String, title: String, episode: String): String? {
        val number = Regex("\\d+").find(episode)?.value?.toIntOrNull()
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
            AppLog.i("desktop-danmaku no match, title=$title, episode=$episode")
            return null
        }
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

    private fun httpText(url: String, headers: Map<String, String> = emptyMap()): String? {
        val client = HttpClients.defaultClient ?: return null
        val builder = Request.Builder().url(url)
        headers.forEach { (key, value) ->
            if (key.isNotBlank() && value.isNotBlank()) builder.header(key, value)
        }
        val request = builder.get().build()
        return runCatching {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                response.body?.string()
            }
        }.getOrNull()
    }

    private fun JsonElement.asObjectOrNull(): JsonObject? = takeIf { it.isJsonObject }?.asJsonObject

    private fun JsonObject.str(key: String): String? {
        val value = get(key) ?: return null
        return if (value.isJsonPrimitive) value.asString else null
    }
}
