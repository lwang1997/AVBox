package com.github.avbox.desktop.data

import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.net.Http
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient

/**
 * 桌面端内置的 B 站直链解析（替代手机侧的本地代理服务）。
 *
 * jar 爬虫（`csp_Bili` / `csp_BiliYS`）把播放地址写成
 * `http://127.0.0.1:<proxyPort>/proxy?do=bili&aid=..&cid=..&qn=..&type=mpd`：
 * 手机端有内置代理去 B 站取 DASH 流并合流，桌面端没有这个服务，
 * 这类地址直接交给播放器只会拿到 `127.0.0.1:-1` 的死链。
 *
 * 这里改为调用 B 站普通播放接口（`fnval=1`，progressive）取**单个 mp4**，
 * 免登录最高 360P（480P 起要 cookie），mpv 带上 Referer 就能直接播。
 */
object DesktopBiliResolver {

    data class Resolved(val url: String, val headers: Map<String, String>, val quality: Int)

    class BiliException(message: String) : Exception(message)

    private val localHosts = setOf("127.0.0.1", "localhost", "0.0.0.0")

    /** 手机侧代理端口在桌面端是 -1（没有服务），非法端口会让 HttpUrl 解析失败，先抹掉。 */
    private val badPort = Regex("""(?i)^(https?://(?:127\.0\.0\.1|localhost|0\.0\.0\.0)):-\d+""")

    private fun parse(rawUrl: String): okhttp3.HttpUrl? =
        badPort.replace(rawUrl, "$1").toHttpUrlOrNull()

    /** 是否是「指向本机代理服务」的 B 站播放地址（pc 端没有该服务，需要自己解析）。 */
    fun isProxyUrl(url: String): Boolean {
        val raw = url.removePrefix("proxy://")
        if (!raw.startsWith("http", ignoreCase = true)) return false
        val parsed = parse(raw) ?: return false
        if (parsed.host.lowercase() !in localHosts) return false
        if (!parsed.encodedPath.contains("/proxy")) return false
        return parsed.queryParameter("do").orEmpty().startsWith("bili", ignoreCase = true)
    }

    /**
     * 把代理地址换成可直连的 mp4 地址。
     *
     * @param headers 播放上下文里的请求头（UA / Referer / cookie），透传给 B 站接口。
     * @throws BiliException 解析失败（含「需要登录」「需要大会员」这类可读原因）。
     */
    suspend fun resolve(
        proxyUrl: String,
        headers: Map<String, String>,
        client: OkHttpClient,
    ): Resolved {
        val parsed = parse(proxyUrl.removePrefix("proxy://"))
            ?: throw BiliException("代理地址不合法：" + proxyUrl.take(80))
        val aid = parsed.queryParameter("aid").orEmpty()
        val cid = parsed.queryParameter("cid").orEmpty()
        if (aid.isEmpty() || cid.isEmpty()) {
            throw BiliException("代理地址缺少 aid/cid：" + proxyUrl.take(80))
        }
        val qn = parsed.queryParameter("qn")?.toIntOrNull()?.takeIf { it > 0 } ?: 32
        val requestHeaders = playbackHeaders(headers)
        var lastError = "未知原因"
        // 投稿视频走 x/player，番剧/影视（PGC）只有 pgc/player 才认，两个都试一次
        for (endpoint in ENDPOINTS) {
            val api = endpoint + "?avid=" + aid + "&cid=" + cid + "&qn=" + qn +
                "&fnval=1&fnver=0&fourk=0"
            val body = try {
                Http.get(api, client) { headers(requestHeaders) }
            } catch (t: Throwable) {
                lastError = "接口请求失败：" + (t.message ?: t.javaClass.simpleName)
                continue
            }
            val root = runCatching { JsonParser.parseString(body).asJsonObject }.getOrNull()
            if (root == null) {
                lastError = "接口返回非 JSON：" + body.take(80)
                continue
            }
            val code = root.intOr("code", -1)
            if (code != 0) {
                val message = root.strOr("message").orEmpty()
                lastError = "code=" + code + (if (message.isEmpty()) "" else "（" + message + "）")
                continue
            }
            // x/player 放 data，pgc/player 放 result
            val data = root.objOrNull("data") ?: root.objOrNull("result") ?: continue
            val url = firstDurlUrl(data)
            if (url == null) {
                lastError = "该视频没有免登录直链（可能需要登录 cookie 或大会员）"
                continue
            }
            val quality = data.intOr("quality", 0)
            AppLog.i(
                "desktop bili resolve aid=" + aid + " cid=" + cid + " qn=" + qn +
                    " -> quality=" + quality + " via=" + endpoint.substringAfter("//").substringBefore("?"),
            )
            return Resolved(url, requestHeaders, quality)
        }
        throw BiliException(lastError)
    }

    private val ENDPOINTS = listOf(
        "https://api.bilibili.com/x/player/playurl",
        "https://api.bilibili.com/pgc/player/web/playurl",
    )

    /** progressive 地址：`data.durl[0].url`，失败退回 `backup_url[0]`。 */
    private fun firstDurlUrl(data: JsonObject): String? {
        val durl = data.getAsJsonArray("durl") ?: return null
        for (element in durl) {
            val item = element.takeIf { it.isJsonObject }?.asJsonObject ?: continue
            item.strOr("url")?.takeIf { it.startsWith("http", ignoreCase = true) }?.let { return it }
            val backup = item.getAsJsonArray("backup_url") ?: continue
            for (candidate in backup) {
                val text = candidate.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
                if (text.startsWith("http", ignoreCase = true)) return text
            }
        }
        return null
    }

    /** 取播放必需的请求头：Referer 固定 B 站，UA/cookie 有就带上（cookie 为空则不写）。 */
    private fun playbackHeaders(input: Map<String, String>): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        var hasReferer = false
        var hasUserAgent = false
        for ((key, value) in input) {
            if (value.isBlank()) continue
            when {
                key.equals("Referer", ignoreCase = true) -> {
                    out["Referer"] = value
                    hasReferer = true
                }
                key.equals("User-Agent", ignoreCase = true) -> {
                    out["User-Agent"] = value
                    hasUserAgent = true
                }
                else -> out[key] = value
            }
        }
        if (!hasReferer) out["Referer"] = "https://www.bilibili.com/"
        if (!hasUserAgent) {
            out["User-Agent"] = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
        }
        return out
    }

    private fun JsonObject.objOrNull(name: String): JsonObject? =
        get(name)?.takeIf { it.isJsonObject }?.asJsonObject

    private fun JsonObject.strOr(name: String): String? {
        val element = get(name) ?: return null
        return (element as? com.google.gson.JsonPrimitive)
            ?.takeIf { it.isString || it.isNumber }?.asString
    }

    private fun JsonObject.intOr(name: String, fallback: Int): Int =
        get(name)?.takeIf { it.isJsonPrimitive }?.asString?.toDoubleOrNull()?.toInt() ?: fallback
}
