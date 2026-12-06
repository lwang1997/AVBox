package com.github.avbox.desktop.data

import com.github.avbox.osc.net.HttpClients
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.net.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import java.io.File
import java.net.URLDecoder
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * 桌面端在线字幕（assrt.net）：搜索 → 选字幕包 → 选文件 → 下载到本地。
 *
 * 选择器与手机端 `SubtitleViewModel` 保持一致；桌面端不依赖 Android，直接用 jsoup + OkHttp。
 * 下载链接是 302 跳转，需要先拿 Location 再取真实文件。
 */
object DesktopSubtitles {

    data class Release(val name: String, val url: String)

    data class SubtitleFile(val name: String, val url: String)

    /** 本地保存失败时保留远端地址，交给播放器直接在线加载。 */
    data class DownloadResult(val localFile: File?, val remoteUrl: String?)

    private const val SEARCH_URL = "https://secure.assrt.net/sub/"
    private const val ASSRT = "https://assrt.net"
    private const val UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/94.0.4606.54 Safari/537.36"

    private val onclickRegex = Regex("""onthefly\("(\d+)","(\d+)","([\s\S]*?)"\)""")

    suspend fun search(keyword: String, page: Int = 1): List<Release> = withContext(Dispatchers.IO) {
        val word = keyword.trim()
        if (word.isEmpty()) return@withContext emptyList()
        val html = Http.get(SEARCH_URL) {
            params("searchword", word)
            params("sort", "rank")
            params("page", page.toString())
            params("no_redir", "1")
        }
        parseSearch(html, word)
    }

    fun parseSearch(html: String, word: String): List<Release> {
        val doc = Jsoup.parse(html)
        val out = ArrayList<Release>()
        val lowerWord = word.lowercase(Locale.ROOT)
        for (item in doc.select(".resultcard .sublist_box_title a.introtitle")) {
            val title = item.attr("title").ifBlank { item.text() }
            val href = item.attr("href")
            if (href.isBlank()) continue
            if (!title.lowercase(Locale.ROOT).contains(lowerWord)) continue
            out.add(Release(title, if (href.startsWith("http")) href else ASSRT + href))
        }
        return out
    }

    /** 字幕包详情页 → 单个字幕文件下载页。 */
    suspend fun files(release: Release): List<SubtitleFile> = withContext(Dispatchers.IO) {
        val html = Http.get(release.url) {
            headers("Referer", "$ASSRT/")
        }
        parseFiles(html)
    }

    fun parseFiles(html: String): List<SubtitleFile> {
        val doc = Jsoup.parse(html)
        val out = ArrayList<SubtitleFile>()
        val items = doc.select("#detail-filelist .waves-effect")
        if (items.isNotEmpty()) {
            for (item in items) {
                val match = onclickRegex.find(item.attr("onclick")) ?: continue
                val fileName = match.groupValues[3]
                if (!isSupported(fileName)) continue
                val name = item.selectFirst("#filelist-name")?.text()
                    ?.takeIf { it.isNotBlank() } ?: fileName
                out.add(
                    SubtitleFile(
                        name,
                        "https://secure.assrt.net/download/${match.groupValues[1]}/-/${match.groupValues[2]}/$fileName",
                    ),
                )
            }
            return out
        }
        val href = doc.selectFirst(".download a#btn_download")?.attr("href").orEmpty()
        if (href.isNotBlank() && isSupported(href)) {
            val raw = href.substringAfterLast('/')
            val name = runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw)
            out.add(SubtitleFile(name, if (href.startsWith("http")) href else ASSRT + href))
        }
        return out
    }

    /** 下载字幕到 `dataDir/subtitles`；本地保存失败时返回远端地址兜底。 */
    suspend fun download(file: SubtitleFile, dataDir: File): DownloadResult =
        withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(file.url)
            .header("Referer", "https://secure.assrt.net")
            .header("User-Agent", UA)
            .get()
            .build()
        // 第一跳：assrt 返回 302 → Location 指向真实文件
        var direct: ByteArray? = null
        var location: String? = null
        val redirectClient = (HttpClients.defaultClient ?: OkHttpClient()).newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
        runCatching {
            redirectClient.newCall(request).execute().use { response ->
                val type = response.header("Content-Type").orEmpty()
                if (response.isSuccessful && !type.startsWith("text", ignoreCase = true)) {
                    direct = response.body?.bytes()
                } else {
                    location = response.header("Location")
                }
            }
        }.onFailure { AppLog.e("echo-desktop subtitle download failed: " + it.message) }

        val resolved = location?.let { loc ->
            if (loc.startsWith("http")) {
                loc
            } else {
                runCatching { java.net.URI(file.url).resolve(loc).toString() }.getOrNull()
            }
        }
        val bytes = direct ?: resolved?.let { target ->
            val client = HttpClients.defaultClient ?: OkHttpClient()
            runCatching {
                client.newCall(
                    Request.Builder().url(target).header("User-Agent", UA).get().build(),
                ).execute().use { it.body?.bytes() }
            }.getOrNull()
        }
        if (bytes == null || !looksLikeSubtitle(bytes)) {
            // assrt 的 CDN 偶发返回错误页：不落盘，交给 mpv 直接在线加载
            AppLog.e("echo-desktop subtitle download invalid, fallback to remote")
            return@withContext DownloadResult(null, resolved)
        }
        val dir = File(dataDir, "subtitles").apply { mkdirs() }
        val ext = supportedExtension(file.url) ?: supportedExtension(file.name) ?: ".srt"
        val base = file.name.substringBeforeLast('.', file.name)
            .replace(Regex("""[\\/:*?"<>|]"""), "_")
            .take(60)
            .ifBlank { "subtitle" }
        var target = File(dir, base + ext)
        var index = 1
        while (target.exists()) {
            target = File(dir, base + "_" + index + ext)
            index++
        }
        val saved = runCatching {
            target.writeBytes(bytes)
            AppLog.i("echo-desktop subtitle saved ${target.absolutePath} bytes=${bytes.size}")
            target
        }.getOrNull()
        return@withContext if (saved != null) {
            DownloadResult(saved, resolved)
        } else {
            DownloadResult(null, resolved)
        }
    }

    /** 拒绝 assrt 错误页/HTML，避免把错误页当字幕塞给播放器。 */
    private fun looksLikeSubtitle(bytes: ByteArray): Boolean {
        if (bytes.isEmpty()) return false
        val head = bytes.copyOf(minOf(bytes.size, 512)).toString(Charsets.UTF_8)
        val lower = head.lowercase(Locale.ROOT)
        if (lower.contains("<errpage") || lower.contains("warnmessage")) return false
        if (lower.contains("<html") || lower.contains("<!doctype html")) return false
        return true
    }

    private fun isSupported(name: String): Boolean = supportedExtension(name) != null

    private fun supportedExtension(name: String): String? {
        val lower = name.lowercase(Locale.ROOT)
        for (ext in listOf(".srt", ".ass", ".ssa", ".stl", ".ttml", ".vtt")) {
            if (lower.endsWith(ext)) return ext
        }
        return null
    }
}
