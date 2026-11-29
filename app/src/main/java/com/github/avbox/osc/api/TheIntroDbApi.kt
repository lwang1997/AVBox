package com.github.avbox.osc.api

import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.KV
import com.github.avbox.osc.util.net.Http
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

data class IntroSegment(val startMs: Long, val endMs: Long)

data class IntroTimestamps(
    val intro: List<IntroSegment>,
    val credits: List<IntroSegment>,
) {
    val hasIntro: Boolean get() = intro.isNotEmpty()

    val hasCredits: Boolean get() = credits.isNotEmpty()

    val isEmpty: Boolean get() = intro.isEmpty() && credits.isEmpty()
}

/**
 * TheIntroDB 社区片头/片尾时间轴。失败静默，不阻塞起播。
 */
object TheIntroDbApi {

    private const val CACHE_TTL_MS = 7L * 24 * 60 * 60 * 1000
    private const val TIMEOUT_MS = 3_000L
    private const val CACHE_KEY_PREFIX = "introdb_"

    suspend fun lookup(tmdbId: Int, mediaType: String, season: Int, episode: Int): IntroTimestamps? {
        if (tmdbId <= 0) return null
        val isTv = mediaType == TmdbApi.MEDIA_TV
        val query = if (isTv) "season=$season&episode=$episode&" else ""
        val url = "https://api.theintrodb.org/v4/media?tmdb_id=$tmdbId&$query"
        cached(url)?.let { return it }
        val body = withTimeoutOrNull(TIMEOUT_MS) {
            runCatching { Http.get(url) }.getOrNull()
        } ?: return null
        val parsed = runCatching { parse(body) }.getOrNull() ?: return null
        store(url, body)
        AppLog.i("echo-introdb hit id=$tmdbId s=$season e=$episode intro=${parsed.intro.size} credits=${parsed.credits.size}")
        return parsed
    }

    private fun parse(json: String): IntroTimestamps {
        val root = JSONObject(json)
        return IntroTimestamps(
            intro = parseSegments(root.optJSONArray("intro")),
            credits = parseSegments(root.optJSONArray("credits")),
        )
    }

    private fun parseSegments(array: JSONArray?): List<IntroSegment> {
        if (array == null) return emptyList()
        val result = ArrayList<IntroSegment>(array.length())
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val start = item.optLong("start_ms", item.optLong("startMs", -1L))
            val end = item.optLong("end_ms", item.optLong("endMs", -1L))
            if (start >= 0) result.add(IntroSegment(start, end))
        }
        return result
    }

    private fun cached(url: String): IntroTimestamps? {
        val raw = KV.get(cacheKey(url), "")
        if (raw.isEmpty()) return null
        val separator = raw.indexOf('|')
        if (separator <= 0) return null
        val expiry = raw.substring(0, separator).toLongOrNull() ?: return null
        if (expiry < System.currentTimeMillis()) return null
        val body = raw.substring(separator + 1)
        return runCatching { parse(body) }.getOrNull()
    }

    private fun store(url: String, body: String) {
        val expiry = System.currentTimeMillis() + CACHE_TTL_MS
        KV.put(cacheKey(url), "$expiry|$body")
    }

    private fun cacheKey(url: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(url.toByteArray())
        return CACHE_KEY_PREFIX + digest.joinToString("") { "%02x".format(it) }.take(32)
    }
}
