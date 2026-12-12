package com.github.avbox.desktop.data

import com.github.avbox.osc.bean.SourceBean
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.net.Http
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.URLEncoder

/** 配置 `parses[]` 的一条解析线路（桌面端独立建模，不复用 Android 的 ParseBean）。 */
data class DesktopParseBean(
    val name: String,
    val url: String,
    val ext: String,
    val type: Int,
)

/** 桌面可用的解析线路，由 [DesktopConfigRepository] 在解析配置时写入。 */
object DesktopParseConfig {
    @Volatile
    var beans: List<DesktopParseBean> = emptyList()
}

/**
 * 配置顶层 `flags[]`：这些名字代表「VIP 平台线路」（youku / qq / iqiyi / bilibili …）。
 *
 * 对齐手机端 `ApiConfig.vipParseFlags`（同样是 `safeJsonStringList(infoJson, "flags")`），
 * 由 [DesktopConfigRepository] 解析配置时写入，play 时原样传给站点脚本/爬虫的
 * `playerContent(flag, id, vipFlags)`。脚本靠它区分「这条线路要不要交给 VIP 解析器」，
 * 传空数组会让部分 py 脚本少走一条兜底分支。
 */
object DesktopVipFlags {
    @Volatile
    var flags: List<String> = emptyList()
}

data class ParseResolution(val url: String, val headers: Map<String, String>)

/**
 * 网页解析线路：把「需要解析」的页面地址换成可播放直链。
 *
 * 与手机端 `PlayUrlResolver` 的口径一致：
 * - `type=1`（及 2/3/4 的常见形态）：GET `解析地址 + urlencode(页面地址)`，从 JSON 取 `url`，
 *   响应 `parse=1` 时再交给嗅探链路解直链；
 * - `type=0`：直接用嗅探链路打开 `解析地址 + 页面地址`；
 * - 按 1 → 2/3/4 → 0 的顺序逐个尝试，首个成功即返回。
 */
object DesktopParseResolver {

    /**
     * 单条线路的总预算：要给「快速嗅探 22 秒 + WebView 兜底 12 秒」留位置。
     * 纯 JSON 接口由 okhttp 自身的 10 秒超时兜住，不会真拖这么久。
     */
    private const val ATTEMPT_TIMEOUT_MS = 40_000L

    /** 快速嗅探（HTTP 抓页 + headless 浏览器）的预算，超时后仍有 WebView 兜底。 */
    private const val FAST_SNIFF_MS = 22_000L

    /** 嗅探链路的兜底 WebView 等待上限。 */
    private const val WEBVIEW_SNIFF_MS = 12_000L

    suspend fun resolve(pageUrl: String, source: SourceBean): ParseResolution? =
        withContext(Dispatchers.IO) {
            if (!pageUrl.startsWith("http", ignoreCase = true)) return@withContext null
            val beans = DesktopParseConfig.beans
            if (beans.isEmpty()) return@withContext null
            val ordered = beans.sortedBy {
                when (it.type) {
                    1 -> 0
                    4, 2, 3 -> 1
                    else -> 2
                }
            }
            for (bean in ordered) {
                val result = withTimeoutOrNull(ATTEMPT_TIMEOUT_MS) {
                    runCatching { tryBean(bean, pageUrl, source) }
                        .onFailure { AppLog.e("echo-desktop parse failed ${bean.name}: " + it.message) }
                        .getOrNull()
                }
                if (result != null) {
                    AppLog.i("echo-desktop parse ok: " + bean.name + " -> " + result.url.take(80))
                    return@withContext result
                }
            }
            AppLog.i("echo-desktop parse: all " + beans.size + " lines failed")
            null
        }

    private suspend fun tryBean(
        bean: DesktopParseBean,
        pageUrl: String,
        source: SourceBean,
    ): ParseResolution? {
        if (bean.url.isBlank()) return null
        val extHeaders = extHeaders(bean.ext)
        // 站点 header 先铺底，解析线路自己的头覆盖上去
        val baseHeaders = mergeHeaders(source.header.orEmpty(), extHeaders)

        return if (bean.type == 0) {
            val target = bean.url + pageUrl
            val sniffed = sniffPlayable(target, baseHeaders) ?: return null
            ParseResolution(sniffed, baseHeaders)
        } else {
            resolveJson(bean, pageUrl, baseHeaders)
        }
    }

    private suspend fun resolveJson(
        bean: DesktopParseBean,
        pageUrl: String,
        baseHeaders: Map<String, String>,
    ): ParseResolution? {
        val endpoint = endpointOf(bean.url, pageUrl)
        val body = Http.get(endpoint) {
            if (baseHeaders.isNotEmpty()) headers(baseHeaders)
        }
        val obj = JsonParser.parseString(body).asJsonObjectOrNull() ?: return null
        val data = obj.get("data")?.takeIf { it.isJsonObject }?.asJsonObject
        val target = obj.str("url")?.takeIf { it.isNotBlank() }
            ?: data?.str("url")?.takeIf { it.isNotBlank() }
            ?: return null
        val url = when {
            target.startsWith("//") -> "https:$target"
            target.startsWith("http", ignoreCase = true) -> target
            else -> return null
        }
        val parse = obj.intOr("parse", data?.intOr("parse", 0) ?: 0)
        val merged = mergeHeaders(baseHeaders, mergeHeaders(headerMap(obj), headerMap(data)))
        if (parse == 1) {
            val sniffed = sniffPlayable(url, merged) ?: return null
            return ParseResolution(sniffed, merged)
        }
        // 解析接口有时返回的是「播放页」而不是直链（没有扩展名，探测不到 #EXTM3U）。
        // 这种情况按嗅探处理，避免把网页当成视频地址交给 mpv。
        if (DesktopSniffer.needsHlsProbe(url) && !DesktopSniffer.isHlsPlaylist(url, merged)) {
            AppLog.i("echo-desktop parse: non-hls " + url.take(80) + " -> sniff")
            val sniffed = sniffPlayable(url, merged) ?: return null
            return ParseResolution(sniffed, merged)
        }
        return ParseResolution(url, merged)
    }

    /**
     * 三层嗅探：HTTP 抓页正则 → headless 浏览器（CDP 监听网络）→ JavaFX WebView。
     *
     * 前两层是阻塞 IO（进程启动、WebSocket 等消息），必须用 [runInterruptible] 包住，
     * 外层 `withTimeoutOrNull` 的取消才能真正打断它们；WebView 那层本身是 suspend。
     */
    private suspend fun sniffPlayable(
        pageUrl: String,
        headers: Map<String, String>,
    ): String? {
        val userAgent = headers.entries
            .firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }?.value
        val fast = withTimeoutOrNull(FAST_SNIFF_MS) {
            runInterruptible(Dispatchers.IO) { DesktopSniffer.sniff(pageUrl, headers) }
        }
        when (fast) {
            is DesktopSniffer.Result.Hit -> return fast.url
            DesktopSniffer.Result.Unreachable -> return null
            else -> Unit
        }
        return DesktopWebSniffer.sniff(pageUrl, userAgent, timeoutMs = WEBVIEW_SNIFF_MS)
    }

    /** `ext` 里的 `header` / `headers` 对象，对齐手机端解析线路的请求头约定。 */
    internal fun extHeaders(ext: String): Map<String, String> {
        if (ext.isBlank()) return emptyMap()
        val obj = runCatching { JsonParser.parseString(ext).asJsonObject }.getOrNull()
            ?: return emptyMap()
        val headerObj = (obj.get("header") ?: obj.get("headers"))
            ?.takeIf { it.isJsonObject }?.asJsonObject ?: return emptyMap()
        return stringMap(headerObj)
    }

    /**
     * 解析接口地址拼接：`{url}` 占位替换优先，否则直接后缀拼接。两边都要 urlencode，
     * 否则页址里的 `?` `&` 会把接口自己的 query 吃掉。
     */
    internal fun endpointOf(parseUrl: String, pageUrl: String): String {
        val encoded = URLEncoder.encode(pageUrl, "UTF-8")
        return if (parseUrl.contains("{url}")) {
            parseUrl.replace("{url}", encoded)
        } else {
            parseUrl + encoded
        }
    }

    /**
     * 合并请求头：键**按大小写不敏感**覆盖，后写者胜。
     *
     * 站点 `header` 与解析线路 `ext.header` 常常各写一份 `User-Agent`（一个 `User-Agent`、
     * 一个 `user-agent`）。按普通 Map 合并会让两个键共存，最终发出两个同名头，
     * 部分站点直接回 400；mpv 的 `--http-header-fields` 同样不认这种重复。
     */
    internal fun mergeHeaders(base: Map<String, String>, extra: Map<String, String>): Map<String, String> {
        val merged = LinkedHashMap<String, String>()
        fun put(key: String, value: String) {
            if (key.isBlank() || value.isBlank()) return
            val existing = merged.keys.firstOrNull { it.equals(key, ignoreCase = true) }
            if (existing != null) merged.remove(existing)
            merged[key] = value
        }
        base.forEach { (key, value) -> put(key, value) }
        extra.forEach { (key, value) -> put(key, value) }
        return merged
    }

    private fun headerMap(obj: JsonObject?): Map<String, String> {
        if (obj == null) return emptyMap()
        val headerObj = (obj.get("header") ?: obj.get("headers"))
            ?.takeIf { it.isJsonObject }?.asJsonObject ?: return emptyMap()
        return stringMap(headerObj)
    }

    private fun stringMap(obj: JsonObject): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        obj.entrySet().forEach { (key, value: JsonElement) ->
            if (value.isJsonPrimitive) map[key] = value.asString
        }
        return map
    }

    private fun JsonObject.str(key: String): String? =
        get(key)?.takeIf { it.isJsonPrimitive }?.asString

    private fun JsonObject.intOr(key: String, def: Int): Int =
        get(key)?.takeIf { it.isJsonPrimitive }?.let { runCatching { it.asInt }.getOrNull() } ?: def

    private fun JsonElement.asJsonObjectOrNull(): JsonObject? =
        takeIf { it.isJsonObject }?.asJsonObject
}
