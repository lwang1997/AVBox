package com.github.avbox.desktop.data

import com.github.avbox.osc.io.FileUtils
import com.github.avbox.osc.net.HttpClients
import com.github.avbox.osc.player.state.PlaybackSettingsState
import com.github.avbox.osc.util.AppLog
import java.io.File
import java.net.URI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request

/**
 * 桌面端 m3u8 去广告：拉取清单 → 净化算法 → 写成本地清单交给 mpv。
 *
 * 主清单（含 `#EXT-X-STREAM-INF`）不能直接净化：广告段在变体媒体清单里，
 * 而 mpv 只会自己挑一档去播，所以这里先落到单档媒体清单再净化。
 * 音视频分离的源（`TYPE=AUDIO`）跳过，否则视频删了广告、音频没删，时间线会错位。
 *
 * 只在设置开启且确实删掉广告段时生效；任何失败都返回 null，
 * 由调用方回落到原始 URL，保证不因净化失败影响起播。
 */
object DesktopM3u8Purifier {

    private const val FILE_PREFIX = "purified-"
    private const val FETCH_TIMEOUT_MS = 6_000L

    suspend fun prepare(url: String, headers: Map<String, String>): String? = withContext(Dispatchers.IO) {
        if (!PlaybackSettingsState.config.m3u8Purify) return@withContext null
        val content = fetch(url, headers) ?: return@withContext null
        if (!content.contains("#EXTM3U")) return@withContext null

        val mediaUrl: String
        val mediaContent: String
        if (content.contains("#EXT-X-STREAM-INF")) {
            if (content.contains("TYPE=AUDIO")) {
                AppLog.i("echo-desktop m3u8 purify: 音视频分离，跳过净化 url=$url")
                return@withContext null
            }
            val variantUrl = pickBestVariant(url, content) ?: return@withContext null
            val variantContent = fetch(variantUrl, headers) ?: return@withContext null
            if (!variantContent.contains("#EXTM3U") || variantContent.contains("#EXT-X-STREAM-INF")) {
                return@withContext null
            }
            mediaUrl = variantUrl
            mediaContent = variantContent
            AppLog.i("echo-desktop m3u8 purify: 主清单选中变体 $variantUrl")
        } else {
            mediaUrl = url
            mediaContent = content
        }

        val base = mediaUrl.substringBefore('#').substringBefore('?').substringBeforeLast('/') + "/"
        val purified = runCatching { M3u8.purify(base, mediaContent, true) }.getOrNull()
        val removed = M3u8.currentAdCount
        if (purified.isNullOrBlank() || removed <= 0) return@withContext null
        val dir = File(FileUtils.getCacheDir(), "m3u8").apply { mkdirs() }
        // 只保留本次会话的最新清单，避免缓存无限增长
        dir.listFiles()?.forEach { if (it.isFile && it.name.startsWith(FILE_PREFIX)) it.delete() }
        val file = File(dir, FILE_PREFIX + System.currentTimeMillis() + ".m3u8")
        if (!runCatching { file.writeText(purified) }.isSuccess) return@withContext null
        AppLog.i("echo-desktop m3u8 purify: removed=$removed url=$mediaUrl -> ${file.absolutePath}")
        file.absolutePath
    }

    private suspend fun fetch(url: String, headers: Map<String, String>): String? = withTimeoutOrNull(FETCH_TIMEOUT_MS) {
        runCatching {
            val client = HttpClients.defaultClient ?: return@runCatching null
            val builder = Request.Builder().url(url)
            headers.forEach { (k, v) ->
                if (k.isNotBlank() && v.isNotBlank()) builder.addHeader(k.trim(), v.trim())
            }
            client.newCall(builder.build()).execute().use { resp ->
                if (!resp.isSuccessful) null else resp.body.string()
            }
        }.getOrNull()
    }

    /** 主清单里挑画质最高的一档：先比分辨率面积，再比码率。相对地址按主清单地址解析。 */
    internal fun pickBestVariant(masterUrl: String, content: String): String? {
        val lines = content.replace("\r\n", "\n").split("\n")
        var bestUrl: String? = null
        var bestArea = -1L
        var bestBandwidth = -1L
        var i = 0
        while (i < lines.size) {
            val line = lines[i].trim()
            if (!line.startsWith("#EXT-X-STREAM-INF")) {
                i++
                continue
            }
            val area = Regex("RESOLUTION=(\\d+)x(\\d+)").find(line)?.let { m ->
                (m.groupValues[1].toLongOrNull() ?: 0L) * (m.groupValues[2].toLongOrNull() ?: 0L)
            } ?: 0L
            val bandwidth = Regex("AVERAGE-BANDWIDTH=(\\d+)").find(line)?.groupValues?.get(1)?.toLongOrNull()
                ?: Regex("BANDWIDTH=(\\d+)").find(line)?.groupValues?.get(1)?.toLongOrNull()
                ?: 0L
            var j = i + 1
            while (j < lines.size && (lines[j].trim().isEmpty() || lines[j].trim().startsWith("#"))) j++
            if (j >= lines.size) break
            val uri = resolve(masterUrl, lines[j].trim())
            if (area > bestArea || (area == bestArea && bandwidth > bestBandwidth)) {
                bestArea = area
                bestBandwidth = bandwidth
                bestUrl = uri
            }
            i = j + 1
        }
        return bestUrl
    }

    internal fun resolve(baseUrl: String, ref: String): String {
        if (ref.startsWith("http://", true) || ref.startsWith("https://", true)) return ref
        return runCatching { URI(baseUrl).resolve(ref).toString() }.getOrDefault(ref)
    }
}
