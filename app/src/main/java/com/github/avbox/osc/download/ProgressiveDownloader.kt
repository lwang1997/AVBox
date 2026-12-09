package com.github.avbox.osc.download

import com.github.avbox.osc.bean.DownloadErrorKind
import com.github.avbox.osc.bean.DownloadTask
import com.github.avbox.osc.util.AppLog

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

import okhttp3.Response

import java.io.File
import java.io.RandomAccessFile
import java.net.URLDecoder
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

internal class DownloadException(
    val errorKind: DownloadErrorKind,
    message: String,
) : Exception(message)

/** 地址后缀不像 m3u8、下载内容却是播放列表：由调用方切换成 HLS 重新下。 */
internal class HlsPlaylistDetectedException : Exception("内容是 m3u8 播放列表")

/** 服务端不支持按段并行（不认 Range / 长度未知 / 文件太小）：回落单连接。 */
internal class RangeUnsupportedException(message: String) : Exception(message)

internal data class DownloadOutput(
    val file: File,
    val ext: String,
    val mime: String,
    val nameHint: String?,
)

internal object ProgressiveDownloader {

    private const val BUFFER_SIZE = 128 * 1024
    private const val MAX_ATTEMPTS = 3
    private const val META_NAME = "payload.meta"
    private const val HEAD_SNIFF_BYTES = 64

    private const val MAX_THREADS = 8

    /** 总长度低于这个值不值得开多连接。 */
    private const val SEGMENTED_MIN_BYTES = 8L * 1024 * 1024

    /** 每段至少 1MB，避免大线程数把中等文件切得太碎。 */
    private const val MIN_CHUNK_BYTES = 1L * 1024 * 1024

    private data class Validators(
        val etag: String? = null,
        val lastModified: String? = null,
    )

    suspend fun download(
        task: DownloadTask,
        onProgress: (downloaded: Long, total: Long) -> Unit,
    ): DownloadOutput = withContext(Dispatchers.IO) {
        val dir = DownloadStorage.tempDir(task.id)
        if (!dir.exists() && !dir.mkdirs()) {
            throw DownloadException(DownloadErrorKind.STORAGE, "无法创建下载目录")
        }
        val part = File(dir, "payload.part")
        val threads = DownloadSettings.threads.coerceIn(1, MAX_THREADS)
        if (threads <= 1) clearChunks(dir)
        var lastError: Throwable? = null
        for (attempt in 1..MAX_ATTEMPTS) {
            currentCoroutineContext().ensureActive()
            try {
                if (threads > 1) {
                    try {
                        return@withContext downloadSegmented(task, dir, part, threads, onProgress)
                    } catch (e: RangeUnsupportedException) {
                        // 服务端不配合分段：清掉残段，走单连接老路。
                        AppLog.i("progressive segmented fallback ${task.id}: ${e.message}")
                        clearChunks(dir)
                    }
                }
                return@withContext downloadOnce(task, part, onProgress)
            } catch (e: CancellationException) {
                throw e
            } catch (e: HlsPlaylistDetectedException) {
                throw e
            } catch (e: DownloadException) {
                if (e.errorKind != DownloadErrorKind.NETWORK) throw e
                lastError = e
                AppLog.i("progressive retry ${task.id} attempt=$attempt: ${e.message}")
                if (attempt < MAX_ATTEMPTS) delay(if (attempt == 1) 1000L else 3000L)
            } catch (th: Throwable) {
                lastError = th
                AppLog.e("DownloadManager", th)
                if (attempt < MAX_ATTEMPTS) delay(if (attempt == 1) 1000L else 3000L)
            }
        }
        throw DownloadException(
            DownloadErrorKind.NETWORK,
            lastError?.message ?: "下载失败",
        )
    }

    /**
     * 多连接分段下载：先用两字节请求探测 Range 支持与总长度，把文件切成 N 段并行拉，
     * 每段独立断点续传，最后顺序合并成 payload.part 交给原有发布流程。
     */
    private suspend fun downloadSegmented(
        task: DownloadTask,
        dir: File,
        part: File,
        threads: Int,
        onProgress: (Long, Long) -> Unit,
    ): DownloadOutput {
        val client = DownloadHttp.client()
        val probeRequest = DownloadHttp.streamRequest(task.url, task.headers)
            .header("Range", "bytes=0-1")
            .build()
        val probe = client.newCall(probeRequest).execute()
        val total: Long
        val disposition: String?
        val contentType: String?
        try {
            when (probe.code) {
                206 -> total = parseTotalFromContentRange(probe.header("Content-Range")) ?: -1L
                // 服务端把 Range 当没看见：单连接还能续传，分段这条路走不通。
                200 -> throw RangeUnsupportedException("服务端不支持 Range")
                401, 403, 410 -> throw DownloadException(DownloadErrorKind.EXPIRED, "下载链接已过期")
                else -> throw RangeUnsupportedException("HTTP ${probe.code}")
            }
            if (total <= SEGMENTED_MIN_BYTES) {
                throw RangeUnsupportedException("文件太小或长度未知")
            }
            disposition = probe.header("Content-Disposition")
            contentType = probe.header("Content-Type")
            writeValidators(part, probe)
        } finally {
            probe.close()
        }

        val chunkCount = threads
            .coerceAtMost(((total + MIN_CHUNK_BYTES - 1) / MIN_CHUNK_BYTES).toInt())
            .coerceAtLeast(1)
        val chunkSize = (total + chunkCount - 1) / chunkCount
        fun chunkStart(index: Int) = index.toLong() * chunkSize
        fun chunkEnd(index: Int) = ((index + 1).toLong() * chunkSize - 1).coerceAtMost(total - 1)

        val chunkFiles = Array(chunkCount) { index -> chunkFile(dir, index) }
        // 之前单连接留下的半成品正好是第 0 段的前缀，直接接管，不浪费已下字节。
        if (part.exists() && !chunkFiles[0].exists()) {
            part.renameTo(chunkFiles[0])
        }

        val validators = readValidators(part)
        var resumed = 0L
        chunkFiles.forEach { file -> resumed += if (file.exists()) file.length() else 0L }
        val downloaded = AtomicLong(resumed.coerceAtMost(total))

        coroutineScope {
            val reporter = launch {
                while (isActive) {
                    delay(300)
                    onProgress(downloaded.get(), total)
                }
            }
            try {
                (0 until chunkCount).map { index ->
                    async(Dispatchers.IO) {
                        downloadChunk(
                            task = task,
                            index = index,
                            start = chunkStart(index),
                            endInclusive = chunkEnd(index),
                            file = chunkFiles[index],
                            validators = validators,
                            downloaded = downloaded,
                        )
                    }
                }.awaitAll()
            } finally {
                reporter.cancel()
            }
        }
        onProgress(total, total)

        // 全部段落就绪后顺序合并回 payload.part，发布流程继续沿用老路径。
        currentCoroutineContext().ensureActive()
        java.io.FileOutputStream(part).use { out ->
            for (index in 0 until chunkCount) {
                currentCoroutineContext().ensureActive()
                val file = chunkFiles[index]
                if (file.length() != chunkEnd(index) - chunkStart(index) + 1) {
                    throw DownloadException(DownloadErrorKind.NETWORK, "分段不完整：$index")
                }
                file.inputStream().use { it.copyTo(out) }
            }
        }
        chunkFiles.forEach { runCatching { it.delete() } }
        return buildOutputFromHeaders(task, part, disposition, contentType)
    }

    private suspend fun downloadChunk(
        task: DownloadTask,
        index: Int,
        start: Long,
        endInclusive: Long,
        file: File,
        validators: Validators,
        downloaded: AtomicLong,
    ) {
        val chunkTotal = endInclusive - start + 1
        var len = if (file.exists()) file.length() else 0L
        if (len > chunkTotal) {
            runCatching { file.delete() }
            len = 0L
        }
        if (len >= chunkTotal) return
        val request = DownloadHttp.streamRequest(task.url, task.headers)
            .header("Range", "bytes=${start + len}-$endInclusive")
        (validators.etag ?: validators.lastModified)?.let { request.header("If-Range", it) }
        val response = DownloadHttp.client().newCall(request.build()).execute()
        try {
            when (response.code) {
                206 -> {
                    val rangeStart = parseRangeStart(response.header("Content-Range"))
                    if (rangeStart != null && rangeStart != start + len) {
                        // 服务端给的起点和段内续传位置对不上，接着写只会拼出坏文件。
                        runCatching { file.delete() }
                        throw DownloadException(DownloadErrorKind.NETWORK, "分段续传位置不一致")
                    }
                }
                // If-Range 校验失败（远端文件已变）或服务端不认分段 Range：整段作废回退单连接。
                200 -> throw RangeUnsupportedException("分段请求被按 200 处理")
                416 -> {
                    runCatching { file.delete() }
                    throw DownloadException(DownloadErrorKind.NETWORK, "分段续传失败，重新开始")
                }
                401, 403, 410 -> throw DownloadException(DownloadErrorKind.EXPIRED, "下载链接已过期")
                else -> throw DownloadException(DownloadErrorKind.NETWORK, "HTTP ${response.code}")
            }
            val body = response.body ?: throw DownloadException(DownloadErrorKind.NETWORK, "空响应体")
            RandomAccessFile(file, "rw").use { raf ->
                raf.seek(len)
                var signatureChecked = len > 0 || index != 0
                body.byteStream().use { input ->
                    val buffer = ByteArray(BUFFER_SIZE)
                    if (!signatureChecked) {
                        // 网络首块可能只有几个字节，先凑够长度再判断是不是播放列表。
                        val head = ByteArray(HEAD_SNIFF_BYTES)
                        var filled = 0
                        while (filled < head.size) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(head, filled, head.size - filled)
                            if (read <= 0) break
                            filled += read
                        }
                        if (looksLikePlaylist(head, filled)) throw HlsPlaylistDetectedException()
                        if (filled > 0) {
                            raf.write(head, 0, filled)
                            downloaded.addAndGet(filled.toLong())
                        }
                    }
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read <= 0) break
                        raf.write(buffer, 0, read)
                        downloaded.addAndGet(read.toLong())
                    }
                }
            }
        } finally {
            response.close()
        }
        // 服务端提前断流：按网络错误处理，外层重试会从段内断点续上。
        if (file.length() < chunkTotal) {
            throw DownloadException(DownloadErrorKind.NETWORK, "分段提前结束：$index")
        }
    }

    private fun chunkFile(dir: File, index: Int): File =
        File(dir, String.format(Locale.ROOT, "payload.p%02d", index))

    private fun clearChunks(dir: File) {
        dir.listFiles()?.forEach { file ->
            val name = file.name
            if (name.startsWith("payload.p") && name != "payload.part") {
                runCatching { file.delete() }
            }
        }
    }

    private suspend fun downloadOnce(
        task: DownloadTask,
        part: File,
        onProgress: (Long, Long) -> Unit,
    ): DownloadOutput {
        val client = DownloadHttp.client()
        var existing = if (part.exists()) part.length() else 0L
        val validators = readValidators(part)
        val builder = DownloadHttp.streamRequest(task.url, task.headers)
        if (existing > 0) {
            builder.header("Range", "bytes=$existing-")
            // 上次记录的校验器还在就用 If-Range：远端文件已变时服务端会返回 200，我们整段重下。
            (validators.etag ?: validators.lastModified)?.let { builder.header("If-Range", it) }
        }
        val response = client.newCall(builder.build()).execute()
        try {
            val code = response.code
            if (code == 401 || code == 403 || code == 410) {
                throw DownloadException(DownloadErrorKind.EXPIRED, "下载链接已过期")
            }
            if (code == 416 && existing > 0) {
                val total = parseTotalFromContentRange(response.header("Content-Range")) ?: existing
                if (total > 0 && existing >= total) {
                    return buildOutput(task, part, response)
                }
                resetPart(part)
                throw DownloadException(DownloadErrorKind.NETWORK, "继续下载失败，重新开始")
            }
            if (code != 200 && code != 206) {
                throw DownloadException(DownloadErrorKind.NETWORK, "HTTP $code")
            }
            if (code == 206 && existing > 0) {
                val start = parseRangeStart(response.header("Content-Range"))
                if (start != null && start != existing) {
                    // 服务端给的起点和我们预期不一致，接着写只会拼出坏文件。
                    resetPart(part)
                    existing = 0L
                    throw DownloadException(DownloadErrorKind.NETWORK, "续传位置不一致，重新开始")
                }
            }
            val body = response.body
            val contentLength = body.contentLength()
            val total = if (code == 206) {
                parseTotalFromContentRange(response.header("Content-Range"))
                    ?: if (contentLength > 0) existing + contentLength else 0L
            } else {
                if (contentLength > 0) contentLength else 0L
            }
            if (code == 200) {
                if (existing > 0) resetPart(part)
                existing = 0L
                writeValidators(part, response)
            }
            RandomAccessFile(part, "rw").use { raf ->
                raf.seek(existing)
                if (code == 200) raf.setLength(0)
                var downloaded = existing
                var lastReport = 0L
                var signatureChecked = existing > 0
                body.byteStream().use { input ->
                    val buffer = ByteArray(BUFFER_SIZE)
                    if (!signatureChecked) {
                        // 网络首块可能只有几个字节，先凑够长度再判断是不是播放列表。
                        val head = ByteArray(HEAD_SNIFF_BYTES)
                        var filled = 0
                        while (filled < head.size) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(head, filled, head.size - filled)
                            if (read <= 0) break
                            filled += read
                        }
                        if (looksLikePlaylist(head, filled)) throw HlsPlaylistDetectedException()
                        if (filled > 0) {
                            raf.write(head, 0, filled)
                            downloaded += filled
                        }
                    }
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer)
                        if (read <= 0) break
                        raf.write(buffer, 0, read)
                        downloaded += read
                        val now = System.currentTimeMillis()
                        if (now - lastReport >= 300) {
                            lastReport = now
                            onProgress(downloaded, total)
                        }
                    }
                }
                onProgress(downloaded, total)
            }
            return buildOutput(task, part, response)
        } finally {
            response.close()
        }
    }

    internal fun looksLikePlaylist(buffer: ByteArray, length: Int): Boolean {
        var index = 0
        if (length >= 3 &&
            buffer[0] == 0xEF.toByte() &&
            buffer[1] == 0xBB.toByte() &&
            buffer[2] == 0xBF.toByte()
        ) {
            index = 3
        }
        while (index < length) {
            val ch = buffer[index].toInt().toChar()
            if (ch != ' ' && ch != '\n' && ch != '\r' && ch != '\t') break
            index++
        }
        val tag = "#EXTM3U"
        if (index + tag.length > length) return false
        for (offset in tag.indices) {
            if (buffer[index + offset] != tag[offset].code.toByte()) return false
        }
        return true
    }

    private fun resetPart(part: File) {
        runCatching { part.delete() }
        runCatching { metaFile(part).delete() }
    }

    private fun metaFile(part: File): File = File(part.parentFile, META_NAME)

    private fun readValidators(part: File): Validators {
        val file = metaFile(part)
        if (!file.exists()) return Validators()
        return runCatching {
            val lines = file.readLines()
            Validators(
                etag = lines.getOrNull(0)?.trim()?.takeIf { it.isNotEmpty() },
                lastModified = lines.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() },
            )
        }.getOrDefault(Validators())
    }

    private fun writeValidators(part: File, response: Response) {
        val etag = response.header("ETag")
        val lastModified = response.header("Last-Modified")
        if (etag == null && lastModified == null) {
            runCatching { metaFile(part).delete() }
            return
        }
        runCatching {
            metaFile(part).writeText((etag ?: "") + "\n" + (lastModified ?: ""))
        }
    }

    private fun buildOutput(task: DownloadTask, part: File, response: Response): DownloadOutput =
        buildOutputFromHeaders(
            task,
            part,
            response.header("Content-Disposition"),
            response.header("Content-Type"),
        )

    private fun buildOutputFromHeaders(
        task: DownloadTask,
        file: File,
        disposition: String?,
        contentType: String?,
    ): DownloadOutput {
        val dispositionName = parseContentDisposition(disposition)
        val urlExt = DownloadStorage.extensionFromUrl(task.url)
        val nameExt = DownloadStorage.extensionFromUrl(dispositionName)
        val mimeExt = DownloadStorage.extensionFromMime(contentType)
        val ext = (nameExt ?: urlExt ?: mimeExt ?: "mp4").lowercase(Locale.ROOT)
        val mime = DownloadStorage.mimeForExtension(ext)
        return DownloadOutput(file, ext, mime, dispositionName)
    }

    private fun parseRangeStart(range: String?): Long? {
        if (range.isNullOrEmpty()) return null
        // 形如 "bytes 100-199/1000"
        val body = range.substringAfter(' ', "")
        return body.substringBefore('-').trim().toLongOrNull()
    }

    private fun parseTotalFromContentRange(range: String?): Long? {
        if (range.isNullOrEmpty()) return null
        val total = range.substringAfterLast('/', "")
        return total.toLongOrNull()?.takeIf { it > 0 }
    }

    private fun parseContentDisposition(value: String?): String? {
        if (value.isNullOrEmpty()) return null
        val utf8 = Regex("filename\\*=UTF-8''([^;]+)", RegexOption.IGNORE_CASE)
            .find(value)?.groupValues?.getOrNull(1)
        if (!utf8.isNullOrEmpty()) {
            return runCatching { URLDecoder.decode(utf8, "UTF-8") }.getOrNull()
        }
        return Regex("filename=\"?([^\";]+)\"?", RegexOption.IGNORE_CASE)
            .find(value)?.groupValues?.getOrNull(1)
    }
}
