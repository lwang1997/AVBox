package com.github.avbox.osc.api

import com.github.avbox.osc.bean.DoubanComment
import com.github.avbox.osc.bean.DoubanSubject
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.KV
import com.github.avbox.osc.util.MD5
import com.github.avbox.osc.util.UserAgentPool
import com.github.avbox.osc.util.net.Http
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.net.URLEncoder
import java.util.Locale
import kotlinx.coroutines.CancellationException

/**
 * 豆瓣只读接口（详情页「豆瓣分 + 外链 + 短评」用）。
 *
 * 三个端点都已实测可用（2026-12）：
 * - `movie.douban.com/j/subject_suggest`：按片名搜条目 id（带 Referer: movie.douban.com）；
 * - `m.douban.com/rexxar/api/v2/subject/{id}/interests`：短评列表（带 Referer: m.douban.com/movie/）；
 * - `m.douban.com/rexxar/api/v2/subject/{id}`：条目详情，取 `rating.value` 评分。
 *
 * 豆瓣对无 Referer / 异常 UA 的请求回 418，因此两组端点各用对应 Referer，UA 走 [UserAgentPool]。
 * 结果全部落 KV 缓存（键前缀 `cache_douban_`），失败不缓存，避免一次网络抖动污染后续访问。
 */
object DoubanApi {

    private const val TAG = "DoubanApi"

    private const val SUGGEST_URL = "https://movie.douban.com/j/subject_suggest?q="
    private const val INTERESTS_URL = "https://m.douban.com/rexxar/api/v2/subject/%s/interests?sort=new_score&start=0&count=%d"
    private const val SUBJECT_URL = "https://m.douban.com/rexxar/api/v2/subject/%s"

    private const val WEB_REFERER = "https://movie.douban.com/"
    private const val MOBILE_REFERER = "https://m.douban.com/movie/"

    // sid2：前缀升级使风控期间写入的 7 天负缓存整体作废（旧键不再读到）。
    private const val SID_CACHE_PREFIX = "cache_douban_sid2_"
    private const val INTERESTS_CACHE_PREFIX = "cache_douban_int_"
    private const val SUBJECT_CACHE_PREFIX = "cache_douban_subj_"

    private const val NEGATIVE_MARK = "-"
    private const val SID_TTL_MS = 30L * 24 * 60 * 60 * 1000
    private const val NEGATIVE_TTL_MS = 7L * 24 * 60 * 60 * 1000
    private const val RATE_LIMIT_TTL_MS = 10L * 60 * 1000
    private const val INTERESTS_TTL_MS = 24L * 60 * 60 * 1000
    private const val SUBJECT_TTL_MS = 7L * 24 * 60 * 60 * 1000

    private const val COMMENT_COUNT = 20

    private const val MAX_SUBJECT_ACTORS = 12

    private const val MAX_INTRO_CHARS = 1000

    /**
     * 解析豆瓣条目 id：源站给了 [knownId] 直接用；否则按片名（+年份）走 suggest 搜索。
     *
     * @return 条目 id；搜不到 / 网络失败返回 null。
     *  真无匹配缓存负结果 7 天；suggest 不可用（空数组/风控页）只短暂避让 10 分钟——
     *  把风控响应当成「豆瓣没这条」会把整类影视的短评锁死一周（实测踩过）。
     */
    suspend fun resolveSubjectId(title: String?, year: Int, knownId: String? = null): String? {
        knownId?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        val query = TmdbApi.cleanTitle(title)
        if (query.isEmpty()) return null
        val digest = MD5.encode(query.lowercase(Locale.ROOT) + "|" + year) ?: return null
        val key = SID_CACHE_PREFIX + digest
        readCached(key)?.let { cached -> return cached.ifEmpty { null } }
        return try {
            val url = SUGGEST_URL + URLEncoder.encode(query, "UTF-8")
            val body = Http.get(url) {
                headers("User-Agent", UserAgentPool.random())
                headers("Referer", WEB_REFERER)
            }
            if (isSuggestUnavailable(body)) {
                AppLog.i("$TAG suggest unavailable q=$query body=${body.take(60)}")
                writeCached(key, RATE_LIMIT_TTL_MS, "")
                return null
            }
            val id = pickSubjectId(body, query, year)
            AppLog.i("$TAG suggest q=$query -> ${id ?: "no-match"} items=${runCatching { JsonParser.parseString(body).asJsonArray.size() }.getOrDefault(-1)}")
            // 真无匹配也缓存负结果，避免每次进详情页都打一遍 suggest。
            writeCached(key, if (id.isNullOrEmpty()) NEGATIVE_TTL_MS else SID_TTL_MS, id.orEmpty())
            id
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.i("$TAG resolveSubjectId fail q=$query msg=${e.message}")
            null
        }
    }

    /**
     * suggest 响应是否不可用：空数组（对热门片也回空 = 疑似风控）或非 JSON（风控页）。
     * 返回 false 才代表「豆瓣收到了请求且确实没有匹配条目」。
     */
    fun isSuggestUnavailable(body: String): Boolean = try {
        val parsed = JsonParser.parseString(body)
        !parsed.isJsonArray || parsed.asJsonArray.size() == 0
    } catch (e: Exception) {
        true
    }

    /** 拉取短评（按热度排序）；失败返回 emptyList（不缓存失败）。 */
    suspend fun interests(subjectId: String): List<DoubanComment> {
        if (subjectId.isEmpty()) return emptyList()
        val key = INTERESTS_CACHE_PREFIX + subjectId
        readCached(key)?.let { return parseInterests(it) }
        return try {
            val url = String.format(Locale.ROOT, INTERESTS_URL, subjectId, COMMENT_COUNT)
            val body = Http.get(url) {
                headers("User-Agent", UserAgentPool.random())
                headers("Referer", MOBILE_REFERER)
            }
            val comments = parseInterests(body)
            // 空结果不落缓存：可能是临时风控页，下次再试。
            if (comments.isNotEmpty()) writeCached(key, INTERESTS_TTL_MS, body)
            comments
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.i("$TAG interests fail id=$subjectId msg=${e.message}")
            emptyList()
        }
    }

    /**
     * 拉取条目详情（评分 + 分类 + 演员 + 简介），供 TMDB 缺失时回退展示。
     * 缓存整包原始 JSON（解析失败自动过期重拉）；失败返回 null（不缓存失败）。
     */
    suspend fun subject(subjectId: String): DoubanSubject? {
        if (subjectId.isEmpty()) return null
        val key = SUBJECT_CACHE_PREFIX + subjectId
        readCached(key)?.let { raw -> parseSubject(raw)?.let { return it } }
        return try {
            val url = String.format(Locale.ROOT, SUBJECT_URL, subjectId)
            val body = Http.get(url) {
                headers("User-Agent", UserAgentPool.random())
                headers("Referer", MOBILE_REFERER)
            }
            val subject = parseSubject(body)
            if (subject != null) writeCached(key, SUBJECT_TTL_MS, body)
            subject
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.i("$TAG subject fail id=$subjectId msg=${e.message}")
            null
        }
    }

    /**
     * suggest 结果挑选，评分制取最高分（同分取先出现的）：
     * 6 = 标题全等 + 年份相同；4 = 互含 + 年份相同；3 = 全等；1 = 互含。
     *
     * 即先按年份是否匹配分档，档内全等优先于互含——年份是最强的消歧信号：
     * 源站「庆余年 第二季」清季号后搜「庆余年」，豆瓣条目叫「庆余年2」，
     * 靠年份 2024 选中第二季而不是 2019 的第一季（全等项）。
     * 互含要求两侧都至少 2 个字符，避免单字标题误伤。
     */
    fun pickSubjectId(body: String, query: String, year: Int): String? {
        val array = try {
            JsonParser.parseString(body).asJsonArray
        } catch (e: Exception) {
            return null
        }
        val normalizedQuery = TmdbApi.normalizeForMatch(query)
        if (normalizedQuery.isEmpty()) return null
        var bestId: String? = null
        var bestScore = 0
        for (element in array) {
            if (!element.isJsonObject) continue
            val item = element.asJsonObject
            val id = item.stringOrNull("id")?.takeIf { it.isNotEmpty() } ?: continue
            val titles = listOfNotNull(item.stringOrNull("title"), item.stringOrNull("sub_title"))
                .mapNotNull { TmdbApi.normalizeForMatch(it).takeIf(String::isNotEmpty) }
            if (titles.isEmpty()) continue
            val exact = titles.any { it == normalizedQuery }
            val contains = !exact && normalizedQuery.length >= 2 &&
                titles.any { t -> t.length >= 2 && (t.contains(normalizedQuery) || normalizedQuery.contains(t)) }
            if (!exact && !contains) continue
            val itemYear = item.stringOrNull("year")?.toIntOrNull() ?: 0
            val yearMatch = year > 0 && itemYear == year
            val score = (if (exact) 3 else 1) + (if (yearMatch) 3 else 0)
            if (score > bestScore) {
                bestScore = score
                bestId = id
            }
        }
        return bestId
    }

    /** 解析 interests 响应；丢弃无文字的纯星级评论（横滑卡没有内容可展示）。 */
    fun parseInterests(body: String): List<DoubanComment> {
        val root = try {
            JsonParser.parseString(body).asJsonObject
        } catch (e: Exception) {
            return emptyList()
        }
        val entries = root.jsonArrayOrNull("interests") ?: return emptyList()
        val comments = ArrayList<DoubanComment>(entries.size())
        for (element in entries) {
            if (!element.isJsonObject) continue
            val item = element.asJsonObject
            val content = item.stringOrNull("comment").orEmpty().trim()
            if (content.isEmpty()) continue
            // 字段可能为 JSON null（getAsJsonObject 会把 JsonNull 强转成 JsonObject 抛 CCE），必须安全取。
            val user = item.jsonObjectOrNull("user")
            val rating = item.jsonObjectOrNull("rating")
            comments.add(
                DoubanComment(
                    content = content,
                    author = user?.stringOrNull("name").orEmpty(),
                    avatar = user?.stringOrNull("avatar").orEmpty(),
                    date = item.stringOrNull("create_time").orEmpty().take(10),
                    // star_count 可能是半星小数（4.5）。kotlin.math.round 在 JVM 上是
                    // 舍入到偶数（4.5→4），展示层要 half-up（4.5→5），故显式 +0.5 取整。
                    starCount = rating?.doubleOrNull("star_count")?.let {
                        (it + 0.5).toInt().coerceIn(0, 5)
                    } ?: 0,
                    usefulCount = item.intOrNull("vote_count") ?: 0,
                ),
            )
        }
        return comments
    }

    /**
     * 解析条目详情：评分（0~10 分转一位小数）、分类、演员名单（仅名字）、简介。
     * 非 JSON / 结构不符返回 null（调用方据此决定是否重拉）。
     */
    fun parseSubject(body: String): DoubanSubject? {
        val root = try {
            JsonParser.parseString(body).asJsonObject
        } catch (e: Exception) {
            return null
        }
        val rating = root.jsonObjectOrNull("rating")
        val score = rating?.doubleOrNull("value")
            ?.takeIf { it > 0.0 }
            ?.let { String.format(Locale.ROOT, "%.1f", it) }
        val genres = root.jsonArrayOrNull("genres")
            ?.mapNotNull { it.takeIf { e -> e.isJsonPrimitive }?.asString?.trim()?.takeIf(String::isNotEmpty) }
            ?.distinct()
            ?: emptyList()
        val actors = root.jsonArrayOrNull("actors")
            ?.mapNotNull { element ->
                if (!element.isJsonObject) return@mapNotNull null
                element.asJsonObject.stringOrNull("name")?.trim()?.takeIf(String::isNotEmpty)
            }
            ?.distinct()
            ?.take(MAX_SUBJECT_ACTORS)
            ?: emptyList()
        val intro = root.stringOrNull("intro")
            ?.trim()
            ?.take(MAX_INTRO_CHARS)
            .orEmpty()
        // 一个字段都没有视为无效响应（例如风控页回了个空对象），让调用方重拉。
        if (score == null && genres.isEmpty() && actors.isEmpty() && intro.isEmpty()) return null
        return DoubanSubject(score = score, genres = genres, actors = actors, intro = intro)
    }

    /** 读缓存：`过期时间戳|负载`；负缓存负载为空串，过期返回 null 视为未命中。 */
    private fun readCached(key: String): String? {
        val raw = try {
            KV.get<String>(key)
        } catch (e: Exception) {
            null
        } ?: return null
        val sep = raw.indexOf('|')
        if (sep <= 0) return null
        val expireAt = raw.substring(0, sep).toLongOrNull() ?: return null
        if (expireAt < System.currentTimeMillis()) return null
        val payload = raw.substring(sep + 1)
        return if (payload.startsWith(NEGATIVE_MARK)) "" else payload
    }

    private fun writeCached(key: String, ttlMs: Long, payload: String) {
        try {
            KV.put(key, "${System.currentTimeMillis() + ttlMs}|$payload")
        } catch (e: Exception) {
            AppLog.i("$TAG cache write fail key=$key msg=${e.message}")
        }
    }

    private fun JsonObject.stringOrNull(key: String): String? =
        get(key)?.takeIf { it.isJsonPrimitive }?.asString

    /** 取对象字段；缺失或为 JSON null 时返回 null（直接用 getAsJsonObject 遇 null 会抛 CCE）。 */
    private fun JsonObject.jsonObjectOrNull(key: String): JsonObject? =
        get(key)?.takeIf { it.isJsonObject }?.asJsonObject

    private fun JsonObject.jsonArrayOrNull(key: String): JsonArray? =
        get(key)?.takeIf { it.isJsonArray }?.asJsonArray

    private fun JsonObject.intOrNull(key: String): Int? =
        get(key)?.takeIf { it.isJsonPrimitive }?.let { runCatching { it.asInt }.getOrNull() }

    private fun JsonObject.doubleOrNull(key: String): Double? =
        get(key)?.takeIf { it.isJsonPrimitive }?.let { runCatching { it.asDouble }.getOrNull() }
}
