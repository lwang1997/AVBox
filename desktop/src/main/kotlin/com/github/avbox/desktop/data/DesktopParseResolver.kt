package com.github.avbox.desktop.data

import com.github.avbox.osc.bean.SourceBean
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.net.Http
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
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

data class ParseResolution(val url: String, val headers: Map<String, String>)

/**
 * 网页解析线路：把「需要解析」的页面地址换成可播放直链。
 *
 * 与手机端 `PlayUrlResolver` 的口径一致：
 * - `type=1`（及 2/3/4 的常见形态）：GET `解析地址 + urlencode(页面地址)`，从 JSON 取 `url`，
 *   响应 `parse=1` 时再交给隐藏 WebView 嗅探直链；
 * - `type=0`：直接用隐藏 WebView 打开 `解析地址 + 页面地址` 嗅探；
 * - 按 1 → 2/3/4 → 0 的顺序逐个尝试，首个成功即返回。
 */
object DesktopParseResolver {

    private const val ATTEMPT_TIMEOUT_MS = 13_000L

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
        // 优先用解析线路自己的头，其次补站点 Referer/UA
        val baseHeaders = LinkedHashMap<String, String>()
        source.header.orEmpty().forEach { (key, value) -> baseHeaders[key] = value }
        baseHeaders.putAll(extHeaders)

        return if (bean.type == 0) {
            val target = bean.url + pageUrl
            val sniffed = DesktopWebSniffer.sniff(
                target,
                baseHeaders["User-Agent"],
                timeoutMs = 12_000L,
            ) ?: return null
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
        val encoded = URLEncoder.encode(pageUrl, "UTF-8")
        val endpoint = if (bean.url.contains("{url}")) {
            bean.url.replace("{url}", encoded)
        } else {
            bean.url + encoded
        }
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
        val merged = LinkedHashMap(baseHeaders)
        merged.putAll(headerMap(obj))
        if (data != null) merged.putAll(headerMap(data))
        if (parse == 1) {
            val sniffed = DesktopWebSniffer.sniff(
                url,
                merged["User-Agent"],
                timeoutMs = 12_000L,
            ) ?: return null
            return ParseResolution(sniffed, merged)
        }
        return ParseResolution(url, merged)
    }

    /** `ext` 里的 `header` / `headers` 对象，对齐手机端解析线路的请求头约定。 */
    private fun extHeaders(ext: String): Map<String, String> {
        if (ext.isBlank()) return emptyMap()
        val obj = runCatching { JsonParser.parseString(ext).asJsonObject }.getOrNull()
            ?: return emptyMap()
        val headerObj = (obj.get("header") ?: obj.get("headers"))
            ?.takeIf { it.isJsonObject }?.asJsonObject ?: return emptyMap()
        return stringMap(headerObj)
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
