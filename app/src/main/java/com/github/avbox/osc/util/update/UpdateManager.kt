package com.github.avbox.osc.util.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings

import androidx.core.content.FileProvider

import com.github.avbox.osc.net.HttpClients
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.KV
import com.github.avbox.osc.util.KVKeys
import com.google.gson.Gson

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

import okhttp3.OkHttpClient
import okhttp3.Request

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * 自更新状态机：启动/手动检查、版本节流、镜像测速下载、拉起系统安装器。
 * 状态只在这里产生，UI 只读 [state]。
 */
object UpdateManager {

    private const val CHECK_INTERVAL_MS = 24L * 60 * 60 * 1000
    private const val PROGRESS_INTERVAL_MS = 200L
    private const val MIN_APK_BYTES = 1024L * 1024L

    /** 最后兜底那一次的耐心：宁可多等也不能失败。 */
    private const val READ_TIMEOUT_SECONDS = 30L

    /** 换源试新地址时「一个字节都不来」的容忍上限：短一点，别让死源把进度拖成僵局。 */
    private const val STALL_TIMEOUT_SECONDS = 12L

    private const val CONNECT_TIMEOUT_SECONDS = 15L

    /** 速度结算窗口：每满 1 秒算一次吞吐，进度行显示与慢源判定共用。 */
    private const val SPEED_WINDOW_MS = 1000L

    /** 低于该吞吐算慢源：实测 gh-proxy.com 9KB/s、gh.nxnow.top 72KB/s 都过不了这条线。 */
    private const val MIN_SPEED_BPS = 100L * 1024L

    /** 连续这么久低于 [MIN_SPEED_BPS] 才换源：偶发抖动不该打断断点续传。 */
    private const val SLOW_SWITCH_MS = 10_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val gson = Gson()

    private val _state = MutableStateFlow(UpdateUiState())
    val state: StateFlow<UpdateUiState> = _state.asStateFlow()

    private var refreshJob: Job? = null
    private var downloadJob: Job? = null

    @Volatile
    private var lastResult: CheckResult = CheckResult.Failed("not checked")

    @Volatile
    private var currentPart: File? = null

    @Volatile
    private var downloadClient: OkHttpClient? = null

    /** 启动时调用：先用缓存即时提示，超过 24h 再后台刷新。 */
    fun checkOnLaunch() {
        runCatching {
            val cached = loadCached()
            if (cached != null &&
                UpdateChecker.isNewer(cached) &&
                canAutoPrompt(cached.versionName)
            ) {
                _state.update { it.copy(available = cached, prompt = cached) }
            }
        }.onFailure { AppLog.e("UpdateManager", "cached update decode failed", it) }

        val lastCheckAt = KV.get(KVKeys.UPDATE_LAST_CHECK_AT, 0L)
        if (System.currentTimeMillis() - lastCheckAt < CHECK_INTERVAL_MS) return
        startRefresh(showPrompt = true)
    }

    /** 手动检查（设置行 / 点击版本号）：绕过节流，结果回调到主线程。 */
    fun checkNow(onResult: (CheckResult) -> Unit) {
        scope.launch {
            val job = synchronized(this@UpdateManager) {
                refreshJob?.takeIf { it.isActive } ?: startRefreshLocked(showPrompt = false)
            }
            job.join()
            val result = lastResult
            withContext(Dispatchers.Main) { onResult(result) }
        }
    }

    /** 记录该版本已提示过，同一版本启动时不再自动弹窗。 */
    fun dismissPrompt() {
        val versionName = _state.value.prompt?.versionName ?: _state.value.available?.versionName
        if (!versionName.isNullOrBlank()) {
            KV.put(KVKeys.UPDATE_PROMPTED_VERSION, versionName)
        }
        _state.update { it.copy(prompt = null) }
    }

    /** 该版本是否已被用户屏蔽自动提醒（弹窗里的勾选框状态）。 */
    fun isMuted(versionName: String): Boolean =
        versionName.isNotBlank() && versionName == mutedVersion()

    /**
     * 屏蔽 / 解除屏蔽某版本的自动提醒：屏蔽后启动与后台检查都不再弹窗，
     * 设置页的手动检查与「可更新至 vX」提示不受影响。
     */
    fun setMuted(versionName: String, muted: Boolean) {
        if (versionName.isBlank()) return
        if (muted) {
            KV.put(KVKeys.UPDATE_MUTED_VERSION, versionName)
        } else if (isMuted(versionName)) {
            KV.put(KVKeys.UPDATE_MUTED_VERSION, "")
        }
    }

    fun startDownload(context: Context, info: UpdateInfo) {
        if (downloadJob?.isActive == true) return
        val appContext = context.applicationContext
        val target = File(updateDir(appContext), info.apkName)
        if (target.isFile && target.length() >= MIN_APK_BYTES && verifyPackage(appContext, target, info)) {
            _state.update { it.copy(download = DownloadState.Ready(target, info)) }
            return
        }

        downloadJob = scope.launch {
            _state.update { it.copy(download = DownloadState.Preparing) }
            val urls = runCatching { UpdateChecker.rankedApkUrls(info.apkUrl) }
                .getOrDefault(listOf(info.apkUrl))
            // 只有一个候选时限速换源没有意义：再慢也得下完，不能直接判失败
            val enforceSlowSwitch = urls.size > 1
            var fallbackUrl: String? = null
            var fallbackSpeed = -1L
            for (url in urls) {
                // 换源先回「准备中」：不然进度与速度会冻结在上一个源的旧值上，看着像卡死
                _state.update { it.copy(download = DownloadState.Preparing) }
                try {
                    val file = downloadOne(appContext, info, url, enforceSlowSwitch, STALL_TIMEOUT_SECONDS)
                    if (!verifyPackage(appContext, file, info)) {
                        file.delete()
                        throw IOException("apk verify failed")
                    }
                    _state.update { it.copy(download = DownloadState.Ready(file, info)) }
                    return@launch
                } catch (e: CancellationException) {
                    throw e
                } catch (e: SlowSourceException) {
                    if (e.speedBps > fallbackSpeed) {
                        fallbackSpeed = e.speedBps
                        fallbackUrl = url
                    }
                    AppLog.e("UpdateManager", "slow source ${e.speedBps} B/s, switch to next: $url")
                } catch (t: Throwable) {
                    AppLog.e("UpdateManager", "download failed: $url", t)
                }
            }
            // 全部没成：拿实测最快的慢源再下一次，这次不再限速 —— 慢也比「下载失败」强
            val retry = fallbackUrl
            if (retry != null) {
                try {
                    val file = downloadOne(appContext, info, retry, false, READ_TIMEOUT_SECONDS)
                    if (verifyPackage(appContext, file, info)) {
                        _state.update { it.copy(download = DownloadState.Ready(file, info)) }
                        return@launch
                    }
                    file.delete()
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    AppLog.e("UpdateManager", "fallback download failed: $retry", t)
                }
            }
            _state.update { it.copy(download = DownloadState.Failed("all mirrors failed")) }
        }
    }

    fun cancelDownload() {
        downloadJob?.cancel()
        downloadJob = null
        currentPart?.delete()
        currentPart = null
        _state.update { it.copy(download = DownloadState.Idle) }
    }

    fun install(context: Context, file: File): InstallResult {
        val pm = context.packageManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !pm.canRequestPackageInstalls()) {
            val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                data = Uri.parse("package:${context.packageName}")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            return runCatching {
                context.startActivity(intent)
                InstallResult.NeedPermission
            }.getOrDefault(InstallResult.Failed)
        }

        val uri = runCatching {
            FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file,
            )
        }.getOrNull() ?: return InstallResult.Failed

        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(intent)
            InstallResult.Started
        }.getOrDefault(InstallResult.Failed)
    }

    private fun startRefresh(showPrompt: Boolean) {
        synchronized(this) {
            refreshJob?.takeIf { it.isActive } ?: startRefreshLocked(showPrompt)
        }
    }

    private fun startRefreshLocked(showPrompt: Boolean): Job {
        refreshJob?.let { if (it.isActive) return it }
        val job = scope.launch { refreshInternal(showPrompt) }
        refreshJob = job
        return job
    }

    private suspend fun refreshInternal(showPrompt: Boolean) {
        _state.update { it.copy(checking = true) }
        val info = try {
            UpdateChecker.fetchLatestRelease()
        } catch (t: Throwable) {
            AppLog.e("UpdateManager", "check failed", t)
            null
        }
        if (info == null) {
            lastResult = CheckResult.Failed("network")
            _state.update { it.copy(checking = false) }
            return
        }

        KV.put(KVKeys.UPDATE_LAST_CHECK_AT, System.currentTimeMillis())
        KV.put(KVKeys.UPDATE_LAST_RESULT, gson.toJson(info))

        if (!UpdateChecker.isNewer(info)) {
            lastResult = CheckResult.UpToDate
            _state.update { it.copy(checking = false, available = null) }
            return
        }

        lastResult = CheckResult.Available(info)
        val shouldPrompt = showPrompt && canAutoPrompt(info.versionName)
        _state.update { current ->
            current.copy(
                checking = false,
                available = info,
                prompt = if (shouldPrompt) info else current.prompt,
            )
        }
    }

    /**
     * 用浏览器打开 APK 直链（走系统默认 https 处理器）。
     * 无可用处理器 / 启动失败返回 false，由调用方提示。
     */
    fun openInBrowser(context: Context, info: UpdateInfo): Boolean {
        val url = info.apkUrl.ifBlank { info.pageUrl }
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.applicationContext.startActivity(intent)
            true
        }.getOrElse {
            AppLog.e("UpdateManager", "open in browser failed", it)
            false
        }
    }

    /**
     * 单个源下到完；[enforceMinSpeed] 为 true 时，持续低于 [MIN_SPEED_BPS] 会抛 [SlowSourceException]
     * 让上层换源（残段留在 .part，下一个源接着下，不从 0 重来）。
     *
     * [stallSeconds] 是「一个字节都不来」的容忍上限：换源试新地址用短的，兜底那一次才用长的。
     */
    private suspend fun downloadOne(
        context: Context,
        info: UpdateInfo,
        url: String,
        enforceMinSpeed: Boolean,
        stallSeconds: Long,
    ): File =
        withContext(Dispatchers.IO) {
            val dir = updateDir(context).apply { mkdirs() }
            val part = File(dir, info.apkName + ".part")
            val target = File(dir, info.apkName)
            currentPart = part

            val progress = Progress(info.sizeBytes)
            // 独立节拍：read() 卡住时它照样打点，进度与速度不会冻结在旧值上——
            // 速度按「本窗口开始至今」的均速算，卡住时分母一直涨，自然掉到 0
            val ticker = scope.launch {
                while (true) {
                    delay(PROGRESS_INTERVAL_MS)
                    if (!progress.streaming) continue
                    val now = System.currentTimeMillis()
                    val elapsed = (now - progress.windowStart).coerceAtLeast(1L)
                    val speedBps = progress.windowBytes * 1000L / elapsed
                    _state.update {
                        it.copy(download = DownloadState.Downloading(progress.downloaded, progress.total, speedBps))
                    }
                }
            }
            try {
                val callClient = client().newBuilder()
                    .readTimeout(stallSeconds, TimeUnit.SECONDS)
                    .build()

                // 断点续传：残段留在 .part，换镜像 / 重试都从上次位置继续，不从 0 重下
                var offset = if (part.isFile) part.length() else 0L
                var retriedFromZero = false
                while (true) {
                    val request = Request.Builder()
                        .url(url)
                        .header("Accept-Encoding", "identity")
                        .apply { if (offset > 0) header("Range", "bytes=$offset-") }
                        .build()

                    var restart = false
                    var downloaded = 0L
                    var total = info.sizeBytes
                    callClient.newCall(request).execute().use { response ->
                        when {
                            // 残段比安装包还长（脏数据）：清掉，本轮从 0 重来一次
                            response.code == 416 && !retriedFromZero -> {
                                part.delete()
                                offset = 0L
                                retriedFromZero = true
                                restart = true
                            }

                            !response.isSuccessful -> throw IOException("HTTP ${response.code}")

                            else -> {
                                // 镜像回 200 = 不支持 Range：截断残段从 0 重写
                                val append = response.code == 206 && offset > 0
                                if (!append) offset = 0L
                                val body = response.body
                                val contentLength = body.contentLength()
                                total = if (append) {
                                    contentRangeTotal(response.header("Content-Range"))
                                        ?: (if (contentLength > 0) contentLength + offset else info.sizeBytes)
                                } else if (contentLength > 0) {
                                    contentLength
                                } else {
                                    info.sizeBytes
                                }

                                downloaded = offset
                                progress.total = total
                                progress.downloaded = downloaded
                                progress.windowStart = System.currentTimeMillis()
                                progress.windowBytes = 0L
                                progress.streaming = true
                                var slowSince = -1L
                                FileOutputStream(part, append).buffered().use { output ->
                                    body.byteStream().use { input ->
                                        val buffer = ByteArray(64 * 1024)
                                        while (true) {
                                            ensureActive()
                                            val read = input.read(buffer)
                                            if (read < 0) break
                                            output.write(buffer, 0, read)
                                            downloaded += read
                                            progress.downloaded = downloaded
                                            progress.windowBytes += read
                                            val now = System.currentTimeMillis()
                                            val windowElapsed = now - progress.windowStart
                                            if (windowElapsed >= SPEED_WINDOW_MS) {
                                                val speedBps = progress.windowBytes * 1000L / windowElapsed
                                                if (enforceMinSpeed && speedBps < MIN_SPEED_BPS) {
                                                    if (slowSince < 0) {
                                                        slowSince = now
                                                    } else if (now - slowSince >= SLOW_SWITCH_MS) {
                                                        throw SlowSourceException(speedBps, url)
                                                    }
                                                } else {
                                                    slowSince = -1L
                                                }
                                                progress.windowStart = now
                                                progress.windowBytes = 0L
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (restart) continue
                    if (downloaded <= 0) throw IOException("empty body")
                    break
                }

                // 与 Release 声明的大小对不上视为没下全：留给下一个镜像续传
                if (info.sizeBytes > 0 && part.length() != info.sizeBytes) {
                    throw IOException("size mismatch: ${part.length()} != ${info.sizeBytes}")
                }

                if (target.exists()) target.delete()
                if (!part.renameTo(target)) throw IOException("rename failed")
                currentPart = null
                target
            } finally {
                ticker.cancel()
                ticker.join()
            }
        }

    /** `Content-Range: bytes 100-999/1000` → 1000；缺失或格式不符返回 null。 */
    private fun contentRangeTotal(header: String?): Long? =
        header?.substringAfterLast('/', "")?.trim()?.toLongOrNull()?.takeIf { it > 0 }

    /** 当前源持续低于最低吞吐：交给上层换下一个源，而不是硬着头皮下完或直接判失败。 */
    private class SlowSourceException(val speedBps: Long, val source: String) :
        IOException("too slow: $speedBps B/s from $source")

    /** 读循环写、节拍协程读的共享进度：跨线程可见，字段一律 @Volatile。 */
    private class Progress(initialTotal: Long) {
        @Volatile
        var streaming: Boolean = false

        @Volatile
        var downloaded: Long = 0L

        @Volatile
        var total: Long = initialTotal

        /** 本速度窗口的起点：卡住时不重置，节拍算出来的速度才会一路掉到 0。 */
        @Volatile
        var windowStart: Long = System.currentTimeMillis()

        @Volatile
        var windowBytes: Long = 0L
    }

    @Suppress("DEPRECATION")
    private fun verifyPackage(context: Context, file: File, info: UpdateInfo): Boolean {
        if (!file.isFile || file.length() < MIN_APK_BYTES) return false
        val archive = context.packageManager.getPackageArchiveInfo(file.absolutePath, 0) ?: return false
        if (archive.packageName != context.packageName) return false
        val expected = info.versionCode ?: return true
        val actual = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            archive.longVersionCode
        } else {
            archive.versionCode.toLong()
        }
        return actual >= expected
    }

    private fun loadCached(): UpdateInfo? {
        val raw = KV.get(KVKeys.UPDATE_LAST_RESULT, "")
        if (raw.isBlank()) return null
        return runCatching { gson.fromJson(raw, UpdateInfo::class.java) }.getOrNull()
    }

    private fun promptedVersion(): String = KV.get(KVKeys.UPDATE_PROMPTED_VERSION, "")

    private fun mutedVersion(): String = KV.get(KVKeys.UPDATE_MUTED_VERSION, "")

    /** 自动弹窗（启动 / 24h 后台刷新）的门槛：已提示过或已屏蔽的版本都不再弹。 */
    private fun canAutoPrompt(versionName: String): Boolean =
        versionName != promptedVersion() && versionName != mutedVersion()

    private fun updateDir(context: Context): File = File(context.cacheDir, "update")

    private fun client(): OkHttpClient {
        downloadClient?.let { return it }
        val base = HttpClients.defaultClient ?: OkHttpClient()
        return base.newBuilder()
            .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()
            .also { downloadClient = it }
    }
}
