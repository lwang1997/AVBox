package com.github.avbox.desktop.data

import com.github.avbox.osc.bean.DownloadErrorKind
import com.github.avbox.osc.bean.DownloadKind
import com.github.avbox.osc.bean.DownloadRequest
import com.github.avbox.osc.bean.DownloadStatus
import com.github.avbox.osc.bean.DownloadTask
import com.github.avbox.osc.download.DownloadSettings
import com.github.avbox.osc.net.HttpClients
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.KV
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.RandomAccessFile
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * 桌面端下载引擎（对齐手机端 DownloadManager 的可落地子集）：
 *
 * - 直链：HTTP Range 续传，落盘到 `~/.avbox/downloads/<文件名>`；
 * - HLS：拉取 m3u8（主列表自动选最高码率），按顺序下载分片并拼接为 .ts；
 *   支持 AES-128（EXT-X-KEY）解密，独立音轨的 HLS 暂不处理。
 * - 任务持久化复用 `:core` 的 [com.github.avbox.osc.data.DownloadRepository]（与手机端同一张表结构）。
 *
 * 并发数 / 自动续传 / 完成提醒统一读取共享的 [DownloadSettings]（与手机端同一个设置页）。
 * 不依赖 Android 的前台服务/通知：关掉窗口后任务停止；重新打开时按设置自动续跑
 * 上次仍在排队/下载的任务，用户主动暂停的任务保持暂停。
 */
object DesktopDownloadManager {

    private const val MIN_FREE_BYTES = 200L * 1024 * 1024
    private const val DB_WRITE_INTERVAL_MS = 1000L
    private const val SPEED_WINDOW_MS = 1000L

    /** 同时下载的任务数上限（来自设置页，1~3），其余保持「排队中」。 */
    private val maxConcurrent: Int
        get() = DownloadSettings.concurrency

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _tasks = MutableStateFlow<List<DownloadTask>>(emptyList())
    val tasks: StateFlow<List<DownloadTask>> = _tasks.asStateFlow()

    private val jobs = ConcurrentHashMap<String, Job>()
    private val running = ConcurrentHashMap.newKeySet<String>()
    private val lastDbWrite = ConcurrentHashMap<String, Long>()
    private val speedSamples = ConcurrentHashMap<String, Pair<Long, Long>>()

    private var downloadDir: File = File(System.getProperty("user.home"), ".avbox/downloads")

    @Volatile
    private var bootstrapped = false

    private val repository get() = DesktopGraph.downloadRepository

    fun bootstrap(root: File) {
        downloadDir = File(root, "downloads").apply { mkdirs() }
        if (bootstrapped) return
        bootstrapped = true
        scope.launch {
            runCatching {
                val unfinished = repository.getUnfinished()
                val now = System.currentTimeMillis()
                val autoResume = DownloadSettings.autoResume
                unfinished.forEach { task ->
                    // 用户主动暂停的任务保持暂停；上次退出时仍在排队/下载的，按设置自动续跑
                    val resumable = task.status == DownloadStatus.QUEUED ||
                        task.status == DownloadStatus.DOWNLOADING
                    val target = if (autoResume && resumable) DownloadStatus.QUEUED else DownloadStatus.PAUSED
                    repository.updateStatus(task.id, target, null, null, now)
                }
                refresh()
                if (autoResume) scheduleNext()
            }.onFailure { AppLog.e("DesktopDownload", it) }
        }
    }

    /** 下载目录（UI 用「打开目录」）。 */
    fun directory(): File {
        downloadDir.mkdirs()
        return downloadDir
    }

    /** 添加任务；相同剧集/地址且未结束时复用已有任务。 */
    fun enqueue(request: DownloadRequest): String? {
        val now = System.currentTimeMillis()
        val existing = _tasks.value.firstOrNull { task ->
            task.active && task.url == request.url && task.vodId == request.vodId &&
                task.episodeIndex == request.episodeIndex && task.playFlag == request.playFlag
        }
        if (existing != null) {
            if (existing.status == DownloadStatus.PAUSED || existing.status == DownloadStatus.FAILED) resume(existing.id)
            return existing.id
        }
        val free = downloadDir.usableSpace
        if (free > 0 && free < MIN_FREE_BYTES) {
            AppLog.e("DesktopDownload", "磁盘空间不足: " + free)
            return null
        }
        val kind = request.kindHint ?: if (request.url.contains(".m3u8", true)) {
            DownloadKind.HLS
        } else {
            DownloadKind.PROGRESSIVE
        }
        val ext = when (kind) {
            DownloadKind.HLS -> "ts"
            DownloadKind.PROGRESSIVE -> extensionFromUrl(request.url) ?: "mp4"
        }
        val fileName = request.fileName ?: buildFileName(request.title, request.episodeName, ext)
        val task = DownloadTask(
            id = UUID.randomUUID().toString(),
            sourceKey = request.sourceKey,
            vodId = request.vodId,
            vodName = request.vodName,
            playFlag = request.playFlag,
            episodeIndex = request.episodeIndex,
            episodeName = request.episodeName,
            rawSeriesUrl = request.rawSeriesUrl,
            url = request.url,
            headers = request.headers,
            kind = kind,
            fileName = fileName,
            dirHint = null,
            totalBytes = 0,
            downloadedBytes = 0,
            segmentsDone = 0,
            segmentsTotal = 0,
            status = DownloadStatus.QUEUED,
            error = null,
            errorKind = null,
            etag = null,
            lastModified = null,
            contentUri = File(downloadDir, fileName).absolutePath,
            createdAt = now,
            updatedAt = now,
            completedAt = 0,
        )
        scope.launch {
            repository.upsert(task)
            refresh()
            scheduleNext()
        }
        return task.id
    }

    fun pause(id: String) {
        // 先同步改本地状态，避免取消后调度器把这条又当成排队任务拉起来
        updateLocal(id) { it.copy(status = DownloadStatus.PAUSED, speedBytesPerSec = 0) }
        jobs.remove(id)?.cancel()
        scope.launch {
            repository.updateStatus(id, DownloadStatus.PAUSED, null, null, System.currentTimeMillis())
        }
    }

    fun resume(id: String) {
        scope.launch {
            val task = repository.get(id) ?: return@launch
            if (task.status == DownloadStatus.COMPLETED) return@launch
            repository.updateStatus(id, DownloadStatus.QUEUED, null, null, System.currentTimeMillis())
            updateLocal(id) { it.copy(status = DownloadStatus.QUEUED, error = null) }
            scheduleNext()
        }
    }

    fun cancel(id: String) {
        updateLocal(id) { it.copy(status = DownloadStatus.CANCELED, speedBytesPerSec = 0) }
        jobs.remove(id)?.cancel()
        scope.launch {
            repository.updateStatus(id, DownloadStatus.CANCELED, null, null, System.currentTimeMillis())
        }
    }

    fun remove(id: String) {
        jobs.remove(id)?.cancel()
        scope.launch {
            val task = _tasks.value.firstOrNull { it.id == id }
            repository.delete(id)
            task?.let { runCatching { File(downloadDir, it.fileName).delete() } }
            refresh()
        }
    }

    fun openFolder(id: String? = null) {
        val target = id?.let { taskId -> _tasks.value.firstOrNull { it.id == taskId } }
            ?.let { File(downloadDir, it.fileName) }
            ?.takeIf { it.exists() }
            ?: directory()
        runCatching {
            java.awt.Desktop.getDesktop().open(if (target.isFile) target.parentFile else target)
        }.onFailure { AppLog.e("DesktopDownload", it) }
    }

    /** 从「排队中」的任务里按顺序补位，最多同时跑 [maxConcurrent] 个。 */
    private fun scheduleNext() {
        while (running.size < maxConcurrent) {
            val next = _tasks.value.firstOrNull {
                it.status == DownloadStatus.QUEUED && it.id !in running
            } ?: return
            start(next)
        }
    }

    private fun start(task: DownloadTask) {
        if (running.size >= maxConcurrent || !running.add(task.id)) return
        jobs.remove(task.id)?.cancel()
        jobs[task.id] = scope.launch {
            try {
                repository.updateStatus(task.id, DownloadStatus.DOWNLOADING, null, null, System.currentTimeMillis())
                updateLocal(task.id) { it.copy(status = DownloadStatus.DOWNLOADING, error = null, errorKind = null) }
                if (task.kind == DownloadKind.HLS) {
                    runHls(task)
                } else {
                    runProgressive(task)
                }
                val done = System.currentTimeMillis()
                repository.updateStatus(task.id, DownloadStatus.COMPLETED, null, null, done)
                updateLocal(task.id) {
                    it.copy(status = DownloadStatus.COMPLETED, completedAt = done, speedBytesPerSec = 0)
                }
                if (DownloadSettings.notifyCompleted) {
                    DesktopNotifier.notify("下载完成", task.fileName)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                AppLog.e("DesktopDownload", t)
                val kind = when (t) {
                    is DownloadFailure -> t.kind
                    else -> DownloadErrorKind.NETWORK
                }
                val now = System.currentTimeMillis()
                repository.updateStatus(
                    task.id,
                    DownloadStatus.FAILED,
                    t.message ?: t.javaClass.simpleName,
                    kind,
                    now,
                )
                updateLocal(task.id) {
                    it.copy(
                        status = DownloadStatus.FAILED,
                        error = t.message ?: t.javaClass.simpleName,
                        errorKind = kind,
                        speedBytesPerSec = 0,
                    )
                }
            } finally {
                jobs.remove(task.id)
                running.remove(task.id)
                speedSamples.remove(task.id)
                lastDbWrite.remove(task.id)
                scheduleNext()
            }
        }
    }

    // ------------------------------------------------------------------ 直链

    private suspend fun runProgressive(task: DownloadTask) {
        val target = File(downloadDir, task.fileName)
        target.parentFile?.mkdirs()
        val client = client()
        var downloaded = if (target.exists()) target.length() else 0L
        if (downloaded > 0 && task.totalBytes > 0 && downloaded >= task.totalBytes) {
            publishProgress(task, downloaded, task.totalBytes)
            return
        }
        val raf = RandomAccessFile(target, "rw")
        try {
            raf.seek(downloaded)
            val request = Request.Builder()
                .url(task.url)
                .apply {
                    task.headers.forEach { (key, value) -> header(key, value) }
                    if (downloaded > 0) header("Range", "bytes=$downloaded-")
                }
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful && response.code != 206) {
                    throw DownloadFailure(DownloadErrorKind.NETWORK, "HTTP " + response.code)
                }
                val body = response.body
                val length = body.contentLength()
                if (response.code == 200 && downloaded > 0) {
                    // 服务器不支持断点续传：清空重下
                    raf.setLength(0)
                    raf.seek(0)
                    downloaded = 0
                }
                val total = if (response.code == 206) downloaded + length else length
                if (total > 0) publishProgress(task, downloaded, total)
                val buffer = ByteArray(128 * 1024)
                var lastPublish = System.currentTimeMillis()
                body.byteStream().use { input ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        raf.write(buffer, 0, read)
                        downloaded += read
                        val now = System.currentTimeMillis()
                        if (now - lastPublish >= 500) {
                            publishProgress(task, downloaded, if (total > 0) total else 0)
                            lastPublish = now
                        }
                    }
                }
                publishProgress(task, downloaded, if (total > 0) total else downloaded)
            }
        } finally {
            runCatching { raf.close() }
        }
    }

    // ------------------------------------------------------------------ HLS

    private suspend fun runHls(task: DownloadTask) {
        var playlistUrl = task.url
        var text = fetchText(playlistUrl, task.headers)
        if (text.contains("#EXT-X-STREAM-INF")) {
            val variant = bestVariant(playlistUrl, text)
                ?: throw DownloadFailure(DownloadErrorKind.UNSUPPORTED, "没有可用清晰度")
            playlistUrl = variant
            text = fetchText(playlistUrl, task.headers)
        }
        val base = playlistUrl.substringBeforeLast('/', playlistUrl)
        val segments = mutableListOf<String>()
        var keyUri: String? = null
        var ivHex: String? = null
        var sequence = 0
        text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.forEach { line ->
            when {
                line.startsWith("#EXT-X-MEDIA-SEQUENCE:") ->
                    sequence = line.substringAfter(':').trim().toIntOrNull() ?: 0
                line.startsWith("#EXT-X-KEY:") -> {
                    val attrs = parseAttributes(line.substringAfter(':'))
                    keyUri = if (attrs["METHOD"] == "AES-128") attrs["URI"]?.let { resolve(base, it) } else null
                    ivHex = attrs["IV"]
                }
                !line.startsWith("#") -> segments.add(resolve(base, line))
            }
        }
        if (segments.isEmpty()) throw DownloadFailure(DownloadErrorKind.UNSUPPORTED, "播放列表没有分片")
        val target = File(downloadDir, task.fileName)
        target.parentFile?.mkdirs()
        target.delete()
        var keyBytes: ByteArray? = null
        var keySource: String? = null
        val total = segments.size
        var downloaded = 0L
        target.outputStream().use { output ->
            segments.forEachIndexed { index, url ->
                var bytes = fetchBytes(url, task.headers)
                val uri = keyUri
                if (uri != null) {
                    if (keyBytes == null || keySource != uri) {
                        keyBytes = fetchBytes(uri, emptyMap())
                        keySource = uri
                    }
                    bytes = decryptAes(bytes, keyBytes, ivHex, sequence + index)
                }
                output.write(bytes)
                downloaded += bytes.size
                publishProgress(task, downloaded, 0, index + 1, total)
            }
        }
        publishProgress(task, downloaded, downloaded, total, total)
    }

    private fun bestVariant(baseUrl: String, master: String): String? {
        val base = baseUrl.substringBeforeLast('/', baseUrl)
        var best: Pair<Long, String>? = null
        var pendingBandwidth = 0L
        master.lineSequence().map { it.trim() }.forEach { line ->
            when {
                line.startsWith("#EXT-X-STREAM-INF:") -> {
                    pendingBandwidth = Regex("BANDWIDTH=(\\d+)")
                        .find(line)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
                }
                line.isNotEmpty() && !line.startsWith("#") -> {
                    if (best == null || pendingBandwidth > best.first) {
                        best = pendingBandwidth to resolve(base, line)
                    }
                }
            }
        }
        return best?.second
    }

    private fun parseAttributes(raw: String): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        raw.split(',').forEach { part ->
            val index = part.indexOf('=')
            if (index > 0) map[part.substring(0, index).trim()] = part.substring(index + 1).trim().trim('"')
        }
        return map
    }

    private fun decryptAes(data: ByteArray, key: ByteArray, ivHex: String?, sequence: Int): ByteArray {
        val iv = if (!ivHex.isNullOrBlank()) {
            val hex = ivHex.removePrefix("0x").removePrefix("0X")
            ByteArray(16) { index ->
                hex.substring(index * 2, index * 2 + 2).toInt(16).toByte()
            }
        } else {
            ByteArray(16) { index -> ((sequence shr ((15 - index) * 8)) and 0xFF).toByte() }
        }
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        return cipher.doFinal(data)
    }

    // ------------------------------------------------------------------ 通用

    private fun client(): OkHttpClient = HttpClients.defaultClient ?: OkHttpClient()

    private fun fetchText(url: String, headers: Map<String, String>): String {
        val request = Request.Builder()
            .url(url)
            .apply { headers.forEach { (key, value) -> header(key, value) } }
            .build()
        client().newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw DownloadFailure(DownloadErrorKind.NETWORK, "HTTP " + response.code)
            return response.body.string()
        }
    }

    private fun fetchBytes(url: String, headers: Map<String, String>): ByteArray {
        val request = Request.Builder()
            .url(url)
            .apply { headers.forEach { (key, value) -> header(key, value) } }
            .build()
        client().newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw DownloadFailure(DownloadErrorKind.NETWORK, "HTTP " + response.code)
            return response.body.bytes()
        }
    }

    private fun publishProgress(
        task: DownloadTask,
        downloaded: Long,
        total: Long,
        segmentsDone: Int = 0,
        segmentsTotal: Int = 0,
    ) {
        val now = System.currentTimeMillis()
        val sample = speedSamples[task.id]
        val speed = if (sample != null && now - sample.first >= SPEED_WINDOW_MS) {
            ((downloaded - sample.second) * 1000 / (now - sample.first)).coerceAtLeast(0)
        } else {
            _tasks.value.firstOrNull { it.id == task.id }?.speedBytesPerSec ?: 0
        }
        speedSamples[task.id] = now to downloaded
        updateLocal(task.id) {
            it.copy(
                downloadedBytes = downloaded,
                totalBytes = if (total > 0) total else it.totalBytes,
                segmentsDone = segmentsDone,
                segmentsTotal = segmentsTotal,
                speedBytesPerSec = speed,
            )
        }
        val last = lastDbWrite[task.id] ?: 0L
        if (now - last >= DB_WRITE_INTERVAL_MS) {
            lastDbWrite[task.id] = now
            scope.launch {
                runCatching {
                    repository.updateProgress(
                        task.id,
                        downloaded,
                        if (total > 0) total else 0,
                        segmentsDone,
                        segmentsTotal,
                        now,
                    )
                }
            }
        }
    }

    private inline fun updateLocal(id: String, transform: (DownloadTask) -> DownloadTask) {
        _tasks.value = _tasks.value.map { if (it.id == id) transform(it) else it }
    }

    private suspend fun refresh() {
        _tasks.value = repository.getAll()
    }

    private fun resolve(base: String, path: String): String = when {
        path.startsWith("http://") || path.startsWith("https://") -> path
        path.startsWith("/") -> {
            val origin = Regex("^(https?://[^/]+)").find(base)?.groupValues?.getOrNull(1).orEmpty()
            origin + path
        }
        else -> base.trimEnd('/') + "/" + path
    }

    private fun extensionFromUrl(url: String): String? {
        val path = url.substringBefore('?').substringBefore('#')
        val name = path.substringAfterLast('/')
        val ext = name.substringAfterLast('.', "")
        return ext.takeIf { it.length in 1..5 && it.all { ch -> ch.isLetterOrDigit() } }?.lowercase()
    }

    private fun buildFileName(title: String, episode: String?, ext: String): String {
        val raw = listOf(title, episode.orEmpty())
            .filter { it.isNotBlank() }
            .joinToString(" - ")
            .ifBlank { "download" }
        val safe = raw.replace(Regex("[\\\\/:*?\"<>|]"), "_").take(120)
        return safe + "." + ext
    }

    private class DownloadFailure(val kind: DownloadErrorKind, message: String) : Exception(message)
}
