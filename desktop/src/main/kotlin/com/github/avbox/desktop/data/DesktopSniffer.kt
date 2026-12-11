package com.github.avbox.desktop.data

import com.github.avbox.osc.net.HttpClients
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.DefaultConfig
import com.github.avbox.osc.util.HeaderGuard
import okhttp3.Request
import java.net.URI
import java.util.concurrent.TimeUnit

/**
 * 桌面端播放地址嗅探编排：HTTP 抓页面 → 正则找地址 → headless 浏览器监听网络。
 *
 * 移植自上游 `DesktopSniffer` + `DesktopMediaProbe`。顺序设计的依据：
 * - 静态播放页（占多数）在第一步就命中，省掉 10 秒级的浏览器启动；
 * - 需要执行播放器脚本的页面交给 CDP，比 JavaFX WebView 更接近真实浏览器；
 * - 两层都拿不到时由 [DesktopWebSniffer]（WebView）兜底，保持原有行为。
 */
internal object DesktopSniffer {

    private const val FETCH_TIMEOUT_MS = 6_000L

    private const val PROBE_TIMEOUT_MS = 3_000L

    private const val PROBE_BYTES = 64

    private const val MAX_HTML_BYTES = 1_500_000

    private const val DEFAULT_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"

    private val KNOWN_MEDIA_SUFFIXES = listOf(
        ".mp4", ".m4v", ".mkv", ".flv", ".ts", ".mov", ".webm", ".avi",
        ".mp3", ".m4a", ".aac", ".wav", ".flac", ".ogg",
    )

    sealed interface Result {
        class Hit(val url: String) : Result
        data object NoMedia : Result
        data object Unreachable : Result
    }

    // ---------------------------------------------------------------- 判定

    /**
     * 地址看起来不像视频直链时才值得去嗅探。`proxy://` 与本地回环地址由宿主自己处理，放过。
     */
    fun needsSniffGuard(url: String): Boolean {
        if (!url.startsWith("http://") && !url.startsWith("https://")) return false
        if (url.contains("/proxy?")) return false
        if (isLoopback(url)) return false
        return !DefaultConfig.isVideoFormat(url)
    }

    /**
     * 地址没有 `.m3u8/.mp4/...` 后缀、也没有扩展名时，需要发一个 Range 请求确认它是不是 HLS，
     * 否则后续按 HLS 起播会拿错 extractor。带明确后缀的直链不必探测。
     */
    fun needsHlsProbe(url: String): Boolean {
        if (!url.startsWith("http://") && !url.startsWith("https://")) return false
        val path = url.substringBefore('?').substringBefore('#').lowercase()
        if (path.endsWith(".m3u8") || path.endsWith(".mpd")) return false
        if (KNOWN_MEDIA_SUFFIXES.any { path.endsWith(it) }) return false
        if (url.contains("m3u8", ignoreCase = true)) return true
        val lastSegment = path.substringAfterLast('/')
        return !lastSegment.contains('.')
    }

    private fun isLoopback(url: String): Boolean {
        val host = runCatching { URI(url).host }.getOrNull() ?: return false
        return host == "127.0.0.1" || host.equals("localhost", ignoreCase = true) ||
            host == "::1" || host == "[::1]"
    }

    /** 读响应头 64 字节判断是否 `#EXTM3U`，用来分辨「真 HLS」与「返回了个网页」。 */
    fun isHlsPlaylist(url: String, headers: Map<String, String>): Boolean {
        if (!url.startsWith("http://") && !url.startsWith("https://")) return false
        val base = HttpClients.defaultClient ?: return false
        val client = base.newBuilder().callTimeout(PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS).build()
        return try {
            val builder = Request.Builder().url(url).get()
            var hasAgent = false
            sendableHeaders(headers).forEach { (name, value) ->
                if (name.equals("User-Agent", ignoreCase = true)) hasAgent = true
                builder.header(name, value)
            }
            if (!hasAgent) builder.header("User-Agent", DEFAULT_UA)
            client.newCall(builder.build()).execute().use { response ->
                if (!response.isSuccessful) return false
                val buffer = ByteArray(PROBE_BYTES)
                var read = 0
                response.body.byteStream().use { stream ->
                    while (read < buffer.size) {
                        val step = stream.read(buffer, read, buffer.size - read)
                        if (step <= 0) break
                        read += step
                    }
                }
                String(buffer, 0, read, Charsets.UTF_8)
                    .trimStart('\uFEFF', ' ', '\t', '\r', '\n')
                    .startsWith("#EXTM3U")
            }
        } catch (th: Throwable) {
            AppLog.i("echo-desktop-hls-probe-failed: " + th.javaClass.simpleName)
            false
        }
    }

    // ---------------------------------------------------------------- 嗅探

    fun sniff(pageUrl: String, headers: Map<String, String>): Result {        val fetch = fetch(pageUrl, headers) ?: return Result.Unreachable
        if (fetch.selfMedia) {
            AppLog.i("echo-desktop-sniff self-media")
            return Result.Hit(pageUrl)
        }
        val html = fetch.html
        if (html != null) {
            DesktopHtmlSniffer.find(html, pageUrl)?.let { hit ->
                AppLog.i("echo-desktop-sniff html-hit: " + hit.take(96))
                return Result.Hit(hit)
            }
        }
        val cdp = DesktopEdgeSniffer.sniff(pageUrl, headers)
        if (cdp != null) return Result.Hit(cdp)
        return Result.NoMedia
    }

    private class Fetch(val html: String?, val selfMedia: Boolean)

    private fun fetch(pageUrl: String, headers: Map<String, String>): Fetch? {
        val base = HttpClients.defaultClient ?: return null
        val client = base.newBuilder().callTimeout(FETCH_TIMEOUT_MS, TimeUnit.MILLISECONDS).build()
        return try {
            val builder = Request.Builder().url(pageUrl).get()
            var hasAgent = false
            sendableHeaders(headers).forEach { (name, value) ->
                if (name.equals("User-Agent", ignoreCase = true)) hasAgent = true
                builder.header(name, value)
            }
            if (!hasAgent) builder.header("User-Agent", DEFAULT_UA)
            client.newCall(builder.build()).execute().use { response ->
                if (!response.isSuccessful) return null
                val type = response.header("Content-Type").orEmpty().lowercase()
                if (type.contains("video/") || type.contains("mpegurl") || type.contains("dash+xml")) {
                    return Fetch(html = null, selfMedia = true)
                }
                if (type.contains("octet-stream") && !pageUrl.contains(".html")) {
                    return Fetch(html = null, selfMedia = true)
                }
                val buffer = ByteArray(MAX_HTML_BYTES)
                var read = 0
                response.body.byteStream().use { stream ->
                    while (read < MAX_HTML_BYTES) {
                        val step = stream.read(buffer, read, MAX_HTML_BYTES - read)
                        if (step <= 0) break
                        read += step
                    }
                }
                Fetch(html = String(buffer, 0, read, Charsets.UTF_8), selfMedia = false)
            }
        } catch (th: Throwable) {
            AppLog.i("echo-desktop-sniff fetch-failed: " + th.javaClass.simpleName)
            null
        }
    }

    private fun sendableHeaders(headers: Map<String, String>): Map<String, String> {
        val filtered = LinkedHashMap<String, String>()
        headers.forEach { (name, value) ->
            if (!HeaderGuard.isSendable(name, value)) return@forEach
            filtered[name] = value
        }
        return filtered
    }
}
