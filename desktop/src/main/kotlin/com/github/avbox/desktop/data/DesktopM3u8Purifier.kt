package com.github.avbox.desktop.data

import com.github.avbox.osc.io.FileUtils
import com.github.avbox.osc.net.HttpClients
import com.github.avbox.osc.player.state.PlaybackSettingsState
import com.github.avbox.osc.util.AppLog
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request

/**
 * 桌面端 m3u8 去广告：拉取媒体清单 → 净化算法 → 写成本地清单交给 mpv。
 *
 * 只在设置开启、目标是 HLS 媒体清单且确实删掉广告段时生效；任何失败都返回 null，
 * 由调用方回落到原始 URL，保证不因净化失败影响起播。
 */
object DesktopM3u8Purifier {

    private const val FILE_PREFIX = "purified-"

    suspend fun prepare(url: String, headers: Map<String, String>): String? = withContext(Dispatchers.IO) {
        if (!PlaybackSettingsState.config.m3u8Purify) return@withContext null
        val client = HttpClients.defaultClient ?: return@withContext null
        val content = withTimeoutOrNull(6_000L) {
            runCatching {
                val builder = Request.Builder().url(url)
                headers.forEach { (k, v) ->
                    if (k.isNotBlank() && v.isNotBlank()) builder.addHeader(k.trim(), v.trim())
                }
                client.newCall(builder.build()).execute().use { resp ->
                    if (!resp.isSuccessful) null else resp.body?.string()
                }
            }.getOrNull()
        } ?: return@withContext null
        // 只处理媒体清单：主清单（多码率）交给 mpv 自行选择，避免误删变体
        if (!content.contains("#EXTM3U") || content.contains("#EXT-X-STREAM-INF")) return@withContext null
        val base = url.substringBefore('#').substringBefore('?').substringBeforeLast('/') + "/"
        val purified = runCatching { M3u8.purify(base, content, true) }.getOrNull()
        val removed = M3u8.currentAdCount
        if (purified.isNullOrBlank() || removed <= 0) return@withContext null
        val dir = File(FileUtils.getCacheDir(), "m3u8").apply { mkdirs() }
        // 只保留本次会话的最新清单，避免缓存无限增长
        dir.listFiles()?.forEach { if (it.isFile && it.name.startsWith(FILE_PREFIX)) it.delete() }
        val file = File(dir, FILE_PREFIX + System.currentTimeMillis() + ".m3u8")
        if (!runCatching { file.writeText(purified) }.isSuccess) return@withContext null
        AppLog.i("echo-desktop m3u8 purify: removed=$removed url=$url -> ${file.absolutePath}")
        file.absolutePath
    }
}
