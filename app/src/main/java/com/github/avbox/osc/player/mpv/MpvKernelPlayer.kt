package com.github.avbox.osc.player.mpv

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.Surface
import android.view.SurfaceHolder
import com.github.avbox.osc.player.core.KernelError
import com.github.avbox.osc.player.core.KernelMediaInfo
import com.github.avbox.osc.player.core.KernelPlayback
import com.github.avbox.osc.player.core.KernelPlayer
import com.github.avbox.osc.player.core.PlayState
import com.github.avbox.osc.player.core.PlaybackStateMachine
import com.github.avbox.osc.player.core.PlayerDecodeKind
import com.github.avbox.osc.player.core.TrackInfo
import com.github.avbox.osc.player.core.TrackInfoBean
import com.github.avbox.osc.player.host.ScreenScale
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.KV
import com.github.avbox.osc.util.KVKeys
import com.github.avbox.osc.util.TrackMemory
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.util.Locale
import `is`.xyz.mpv.MPVLib
import `is`.xyz.mpv.MPVLib.MpvEvent

/**
 * Android 端 libmpv 播放内核。
 *
 * 与 [com.github.avbox.osc.player.ExoPlayer] 一样实现 [:core] 的 [KernelPlayer] 契约，
 * 状态推进复用 `PlaybackStateMachine`，因此播放页/弹幕/进度逻辑无需感知内核差异。
 *
 * 线程模型：所有 mpv 属性/事件/日志回调都切到主线程再改状态（libmpv 回调线程不固定）。
 */
class MpvKernelPlayer(context: Context) : KernelPlayer(), AvboxMpvView.Host {

    private val appContext: Context = context.applicationContext

    val stateMachine = PlaybackStateMachine()

    private val main = Handler(Looper.getMainLooper())

    private var view: AvboxMpvView? = null

    // ---- 待起播内容 ----
    private var pendingPath: String? = null

    private var pendingHeaders: Map<String, String>? = null

    private var loadRequested = false

    private var awaitingPrepared = false

    // ---- 时间轴与缓冲 ----
    private var durationMs: Long = 0L

    private var positionMs: Long = 0L

    private var cacheTimeMs: Long = 0L

    private var bufferingPercent: Int = 0

    private var tcpSpeedValue: Long = 0L

    private var speedValue: Float = 1f

    private var pendingSpeed: Float? = null

    private var volumeValue: Float = 1f

    // ---- 视频参数 ----
    private var videoWidth: Int = 0

    private var videoHeight: Int = 0

    /** dwidth / dheight 是两条独立属性事件：各存一半，凑齐才更新 videoWidth/videoHeight。 */
    private var pendingVideoWidth: Int = 0

    private var pendingVideoHeight: Int = 0

    private var codedWidth: Int = 0

    private var codedHeight: Int = 0

    private var videoRotation: Int = 0

    private var videoAspect: Double = 0.0

    private var videoCodecName: String = ""

    private var pixelFormat: String = ""

    private var primaries: String = ""

    private var gamma: String = ""

    private var sigPeak: Double = 0.0

    private var videoBitrate: Long = 0L

    private var estimatedFps: Float = 0f

    private var frameDropCount: Long = 0L

    private var decoderDropCount: Long = 0L

    private var hwdecCurrent: String = ""

    // ---- 音频参数 ----
    private var audioCodecName: String = ""

    private var audioChannels: Int = 0

    private var audioSampleRate: Int = 0

    private var audioBitrate: Long = 0L

    // ---- 播放控制 ----
    private var eofReached = false

    /** 是否是我们主动 stop/reset 引发的 END_FILE；这类结束不算播放失败。 */
    private var stopRequested = false

    /** stopRequested 的生效窗口起点，避免空闲时发的 stop 永久吞掉后续真实错误。 */
    private var stopRequestedAt = 0L

    private fun markStopRequested() {
        stopRequested = true
        stopRequestedAt = System.currentTimeMillis()
    }

    /** release 之后到达的异步回调统一丢弃，避免已离场的内核再改状态。 */
    @Volatile
    private var released = false

    private var looping = false

    private var renderingStarted = false

    /** 画面增强/预设是否已按真实像素尺寸应用过一次（换集要复位）。 */

    private var rebufferCount = 0

    private var lastPausedForCache = false

    private var subtitleDelayMs = 0

    private var contentKey: String = ""

    private var diskCacheEnabled = false

    private var liveMode = false

    private var lastScreenScale = 0

    // ---- 错误分类（供重试阶梯取用） ----
    private var errKind = KernelError.KIND_UNKNOWN

    private var errTrackKind = KernelError.TRACK_UNKNOWN

    private var errHttpStatus = 0

    private var errCodeName: String? = null

    private var errTenBit = false

    private var errExceedsCapability = false

    private val recentErrorLogs = ArrayDeque<String>()

    // ---- 轨道缓存 ----
    private var trackSnapshot: TrackInfo = TrackInfo()

    private var trackCount = 0

    private var trackParsedAt = 0L

    /** 轨道记忆是否待恢复：UI 会在起播前调用 [restoreTracks]，那时 track-list 还不存在。 */
    private var restoreTracksPending = false

    override val playState: PlayState
        get() = stateMachine.currentState

    override val stateFlow: StateFlow<PlayState>
        get() = stateMachine.state

    override val isPlaying: Boolean
        get() = isInitialized() && view?.getFlag("pause") == false

    override val currentPosition: Long
        get() = positionMs

    override val duration: Long
        get() = durationMs

    /**
     * 缓冲百分比按「已缓冲时长 / 总时长」折算（与 EXO 的 bufferedPercentage 同语义）。
     * 不能用 `cache-buffering-state`：那是解复用器水位填充度，播到 90% 时它可能仍是 100。
     */
    override val bufferedPercentage: Int
        get() {
            if (durationMs <= 0L) return 0
            val ratio = (cacheTimeMs * 100.0 / durationMs).toInt()
            return ratio.coerceIn(0, 100)
        }

    override val tcpSpeed: Long
        get() = tcpSpeedValue

    override val speed: Float
        get() = speedValue

    // ==================== 生命周期 ====================

    override fun initPlayer() {
        stateMachine.onReset()
        loadRequested = false
        awaitingPrepared = false
        eofReached = false
        renderingStarted = false
        rebufferCount = 0
        positionMs = 0L
        durationMs = 0L
        cacheTimeMs = 0L
        bufferedPercentReset()
        clearError()
        trackSnapshot = TrackInfo()
        trackCount = 0
        liveMode = runCatching { KV.get(KVKeys.PLAYER_IS_LIVE, false) }.getOrDefault(false)
        diskCacheEnabled = runCatching { KV.get(KVKeys.PLAY_CACHE, false) }.getOrDefault(false)
        AppLog.i("echo-kernel:mpv-init live=$liveMode diskCache=$diskCacheEnabled")
    }

    /** 由 [MpvRenderView.attachToPlayer] 调用；此时才真正 create/init libmpv。 */
    fun attachView(target: AvboxMpvView) {
        released = false
        view = target
        target.host = this
        AppLog.i(
            "echo-kernel:mpv-attachView init=${target.isInitialized}"
                + " view=${System.identityHashCode(target)}"
                + " size=${target.width}x${target.height}"
                + " surface=${runCatching { target.holder.surface?.isValid == true }.getOrDefault(false)}",
        )
        if (!target.isInitialized) {
            val configDir = File(appContext.filesDir, "mpv").absolutePath
            val cacheDir = File(appContext.cacheDir, "mpv").absolutePath
            val diskDir = File(appContext.cacheDir, "mpv-cache")
            if (diskCacheEnabled) runCatching { diskDir.mkdirs() }
            MpvOptions.cacheDirPath = diskDir.absolutePath
            // http-proxy 是 init-only：必须在 start（内部 MPVLib.init）之前写进视图
            target.httpProxy = currentHttpProxy()
            runCatching {
                target.start(configDir, cacheDir, isSoftDecode(), MpvCaBundle.ensure(appContext))
            }.onFailure {
                AppLog.e("echo-kernel:mpv-init-fail ${it.message}")
                stateMachine.onError()
                playerEventListener?.onError()
                return
            }
        }
        applyRuntimeOptions()
        // 起播前先按 KV 下发一次字幕样式：ASS/SRT 的首帧字幕不用等 FILE_LOADED 才正确
        applySubtitleStyle(target)
        if (loadRequested) loadPending()
    }

    fun detachView() {
        view?.host = null
        view = null
    }

    override fun release() {
        AppLog.i("echo-kernel:mpv-release view=${view?.let { System.identityHashCode(it) }}")
        released = true
        main.removeCallbacksAndMessages(null)
        view?.hideSurface()
        view?.stop()
        detachView()
        loadRequested = false
        awaitingPrepared = false
        stateMachine.onReset()
    }

    override fun keepRenderViewOnReset(): Boolean = false

    // ==================== 起播 ====================

    override fun setDataSource(path: String, headers: Map<String, String>?) {
        pendingPath = path
        pendingHeaders = headers
        loadRequested = false
        awaitingPrepared = false
        eofReached = false
        renderingStarted = false
        clearError()
        stateMachine.onContentReplaced()
        // 与 ExoPlayer.setDataSource 对齐：换片必须重置 Anime4K 会话态
        // （面板「本次播放」的 sessionForced / sessionDisabled）。漏掉这行会让
        // mpv 下强制态跨片永久残留——表现为「分辨率超过上限却自动开了 Anime4K」。
        com.github.avbox.osc.player.effect.PictureEffects.onContentReplaced(path)
        // 清掉上一条视频的分辨率残留：否则新片参数出来前面板显示旧值（实测 960x540）、
        // Anime4K 按旧分辨率误挂、小窗盒子按旧比例算。新片尺寸由 onVideoReconfig /
        // dwidth+dheight 事件重新凑齐，空窗期各处都有 >0 保护（与冷启动路径一致）。
        videoWidth = 0
        videoHeight = 0
        pendingVideoWidth = 0
        pendingVideoHeight = 0
        AppLog.i("echo-mpv-setDataSource:$path")
    }

    /** 当前视频显示尺寸（mpv dwidth/dheight，已含旋转）；未解析时为 0x0。 */
    fun displaySize(): IntArray = intArrayOf(videoWidth, videoHeight)

    override fun prepareAsync() {
        loadRequested = true
        stateMachine.onPrepareRequested()
        if (view?.isInitialized == true) {
            loadPending()
        } else {
            AppLog.i("echo-mpv-prepare-deferred")
        }
    }

    private fun loadPending() {
        val target = view
        val path = pendingPath
        if (target == null || !target.isInitialized || path == null) return
        if (awaitingPrepared) {
            // 已经发过 loadfile，重挂载不必再发一次
            loadRequested = false
            return
        }
        if (!target.ensureSurfaceAttached()) {
            // surface 还没挂上就 loadfile，mpv 的 android VO 会 "Missing surface pointer"
            // 直接 fatal 且不会自动重试。保留 loadRequested，等 surfaceCreated 回调再来。
            // showSurface 必须放在这之后：它会把 vo 恢复成 gpu，surface 未挂就恢复等于
            // 逼 VO 在空指针上初始化（14ms 抢跑窗口，真机踩过）。
            AppLog.i("echo-mpv-defer-surface:$path")
            target.showSurface()
            return
        }
        target.showSurface()
        applyHeaders(pendingHeaders)
        applyPlaybackTuning(target, path)
        val start = startPosition / 1000.0
        target.setProperty("start", String.format(Locale.US, "%.3f", maxOf(0.0, start)))
        target.setPropertyFlag("pause", true)
        applyPendingSpeed(target)
        applyVolume(target)
        awaitingPrepared = true
        renderingStarted = false
        markStartPositionApplied()
        target.command("loadfile", path, "replace")
        // loadfile 已下发即视为本次载入完成；不清会让后续视图重挂载再次 loadPending，
        // 把正在播的内容从头重载（进度跳回续播点）。MPVLib 是进程级单例，重挂载只需重连 surface。
        loadRequested = false
        AppLog.i("echo-mpv-loadfile:$path start=${start}s")
    }

    private fun applyPendingSpeed(target: AvboxMpvView) {
        val pending = pendingSpeed ?: return
        target.setPropertyDouble("speed", pending.toDouble())
        pendingSpeed = null
    }

    /**
     * 站点 header 只能走 `http-header-fields`。
     * 全局 `user-agent` 会和源自带的 UA 叠加成重复头 → 服务器 400/403（mgzy 源实测）。
     */
    private fun applyHeaders(headers: Map<String, String>?) {
        val value = headers
            ?.filterKeys { !it.equals("Range", ignoreCase = true) }
            ?.entries
            ?.joinToString(",") { (k, v) -> "$k: $v" }
            ?.takeIf { it.isNotBlank() }
        view?.setProperty("http-header-fields", value ?: "")
        AppLog.i("echo-mpv-headers keys=${headers?.size ?: 0} value=${value ?: "-"}")
    }

    /** 每片源都会变的运行期调优：直播/点播、磁盘缓存、解码方式、字距延时。 */
    private fun applyPlaybackTuning(target: AvboxMpvView, path: String) {
        target.setProperty("hwdec", if (isSoftDecode()) MpvOptions.HWDEC_OFF else MpvOptions.HWDEC)
        if (liveMode) {
            // 直播低延迟：不等待缓存填充、缩短前瞻
            target.setPropertyFlag("cache-pause", false)
            target.setPropertyDouble("demuxer-readahead-secs", 1.0)
            target.setPropertyDouble("cache-secs", 3.0)
            target.setProperty("demuxer-max-bytes", "48MiB")
        } else {
            target.setPropertyFlag("cache-pause", true)
            target.setPropertyDouble("demuxer-readahead-secs", 20.0)
            target.setProperty("demuxer-max-bytes", "150MiB")
        }
        applyDiskCache(target)
        if (subtitleDelayMs != 0) {
            target.setPropertyDouble("sub-delay", subtitleDelayMs / 1000.0)
        }
        AppLog.i("echo-mpv-tuning live=$liveMode cache=$diskCacheEnabled soft=${isSoftDecode()} path=$path")
    }

    private fun applyDiskCache(target: AvboxMpvView) {
        val dir = File(appContext.cacheDir, "mpv-cache")
        if (diskCacheEnabled) dir.mkdirs()
        target.setProperty("demuxer-cache-dir", dir.absolutePath)
        target.setPropertyFlag("cache-on-disk", diskCacheEnabled)
        val effective = target.getFlag("cache-on-disk")
        if (effective != null && effective != diskCacheEnabled) {
            // 该构建不支持运行期切换：明确报出，不做静默降级
            AppLog.e("echo-mpv-disk-cache-unsupported want=$diskCacheEnabled got=$effective")
        }
    }

    private fun applyRuntimeOptions() {
        val target = view ?: return
        target.setProperty("hwdec", if (isSoftDecode()) MpvOptions.HWDEC_OFF else MpvOptions.HWDEC)
        applyVolume(target)
        target.setProperty("loop-file", if (looping) "inf" else "no")
        if (liveMode) target.setPropertyFlag("cache-pause", false)
        // init 之后代理仍可能变化（用户现开/现关）：支持运行期改的版本会立即生效，
        // 不支持时静默失败，至少首次 attach 那次已经写对了。
        target.setProperty("http-proxy", currentHttpProxy().orEmpty())
        MpvAnime4k.clear(target)
    }

    /** 内嵌 mihomo 的本地混合端口 → mpv 要的代理 URL；未运行时返回 null（走直连）。 */
    private fun currentHttpProxy(): String? = runCatching {
        val running = com.github.avbox.osc.proxy.ProxyController.state.value as? com.github.avbox.osc.proxy.ProxyState.Running
        running?.port?.takeIf { it > 0 }?.let { "http://127.0.0.1:$it" }
    }.getOrNull()

    private fun isSoftDecode(): Boolean =
        runCatching { KV.get(KVKeys.EXO_DECODE, "硬解码") == "软解码" }.getOrDefault(false) // i18n: keep

    // ==================== 播放控制 ====================

    override fun start(): Boolean {
        if (!isInitialized()) return false
        view?.setPropertyFlag("pause", false)
        stateMachine.onPlayRequested()
        return true
    }

    override fun pause(): Boolean {
        if (!isInitialized()) return false
        if (!isPlaying) return false
        view?.setPropertyFlag("pause", true)
        stateMachine.onPauseRequested()
        return true
    }

    override fun stop(): Boolean {
        if (!isInitialized()) return false
        if (playState == PlayState.PAUSED) return false
        markStopRequested()
        view?.command("stop")
        stateMachine.onStopRequested()
        return true
    }

    override fun abortStart() {
        stateMachine.onStartAborted()
    }

    override fun reset() {
        if (isInitialized()) {
            markStopRequested()
            view?.command("stop")
        }
        loadRequested = false
        awaitingPrepared = false
        eofReached = false
        renderingStarted = false
        positionMs = 0L
        durationMs = 0L
        cacheTimeMs = 0L
        bufferedPercentReset()
        stateMachine.onReset()
    }

    override fun seekTo(time: Long) {
        if (!isInitialized()) return
        if (stateMachine.currentState == PlayState.PAUSED) {
            stateMachine.onSeekWhilePaused()
        }
        val target = maxOf(0L, time)
        // mpv 在暂停态 seek 完成后不一定回灌 time-pos（画面已跳、进度条不动）。
        // 先乐观更新本地位置，后续 time-pos 回调再校正。
        positionMs = target
        val sec = target / 1000.0
        view?.command("seek", String.format(Locale.US, "%.3f", sec), "absolute", "exact")
    }

    override fun setVolume(leftVolume: Float, rightVolume: Float) {
        volumeValue = leftVolume.coerceIn(0f, 1f)
        if (!isInitialized()) return
        applyVolume(view ?: return)
    }

    private fun applyVolume(target: AvboxMpvView) {
        target.setPropertyDouble("volume", (volumeValue * 100.0))
    }

    override fun setLooping(isLooping: Boolean) {
        looping = isLooping
        if (!isInitialized()) return
        view?.setProperty("loop-file", if (isLooping) "inf" else "no")
    }

    override fun setOptions() {
        val target = view ?: return
        if (looping) target.setProperty("loop-file", "inf")
    }

    override fun setSpeed(speed: Float) {
        speedValue = speed
        val target = view
        if (target == null || !target.isInitialized) {
            pendingSpeed = speed
            return
        }
        target.setPropertyDouble("speed", speed.toDouble())
    }

    override fun setSurface(surface: Surface?) {
        // Surface 由 AvboxMpvView 自己接管（SurfaceHolder.Callback），这里只做清理。
        if (surface == null) {
            runCatching { MPVLib.detachSurface() }
            view?.markSurfaceDetached()
        }
    }

    override fun setDisplay(holder: SurfaceHolder?) = Unit

    override fun detachVideoSurface() {
        if (!isInitialized()) {
            view?.hideSurface()
            return
        }
        runCatching {
            view?.setProperty("vo", "null")
            MPVLib.detachSurface()
        }
        view?.markSurfaceDetached()
        view?.hideSurface()
    }

    /**
     * 同片接管重进不走 loadfile → 没有 loadPending 兜底 showSurface，
     * INVISIBLE 的 SurfaceView 不会再收 surfaceCreated，vo 停在 null = 有声无画
     * （2026-12-18 真机日志实锤：13:01 退出 hide，13:02 接管重进，直到进程重启无 surface created）。
     * 这里是接管路径唯一能把视图拉回 VISIBLE 的时机。
     */
    override fun onVideoWindowAttached() {
        val target = view ?: return
        if (!target.isInitialized) return
        target.showSurface()
        if (target.ensureSurfaceAttached()) {
            target.setProperty("vo", MpvOptions.VO)
        }
        AppLog.i("echo-mpv-window-attached ready=${target.surfaceReady}")
    }

    // ==================== 画面参数 ====================

    override fun setVideoAspectOverride(aspect: Float) {
        val value = if (aspect <= 0f) "-1" else String.format(Locale.US, "%.4f", aspect)
        view?.setProperty("video-aspect-override", value)
    }

    override fun setVideoRotation(degree: Int) {
        view?.setPropertyInt("video-rotate", ((degree % 360) + 360) % 360)
    }

    /**
     * 与 EXO 的 `SCREEN_SCALE_*` 对齐。
     *
     * mpv 没有"缩放模式"概念，等价做法是 aspect 覆盖 + panscan：
     * - 默认/原始比例 → aspect 自动、panscan 0
     * - 16:9 / 4:3 → 覆盖比例（可能留黑边）
     * - 铺满 → 覆盖成表面比例（拉伸）
     * - 居中裁剪 → panscan 1（等比放大到填满再裁）
     */
    fun applyScreenScale(scaleType: Int, viewWidth: Int, viewHeight: Int) {
        val target = view ?: return
        lastScreenScale = scaleType
        when (scaleType) {
            SCREEN_SCALE_16_9 -> {
                target.setPropertyDouble("panscan", 0.0)
                setVideoAspectOverride(16f / 9f)
            }

            SCREEN_SCALE_4_3 -> {
                target.setPropertyDouble("panscan", 0.0)
                setVideoAspectOverride(4f / 3f)
            }

            SCREEN_SCALE_MATCH_PARENT -> {
                target.setPropertyDouble("panscan", 0.0)
                if (viewWidth > 0 && viewHeight > 0) {
                    setVideoAspectOverride(viewWidth.toFloat() / viewHeight)
                }
            }

            SCREEN_SCALE_CENTER_CROP -> {
                setVideoAspectOverride(0f)
                target.setPropertyDouble("panscan", 1.0)
            }

            else -> {
                setVideoAspectOverride(0f)
                target.setPropertyDouble("panscan", 0.0)
            }
        }
    }

    // ==================== 轨道与字幕 ====================

    override fun getTrackInfo(): TrackInfo {
        if (!isInitialized()) return trackSnapshot
        val count = view?.getInt("track-list/count") ?: 0
        if (count == trackCount && trackParsedAt > 0L) return trackSnapshot
        trackCount = count
        trackParsedAt = System.currentTimeMillis()
        val info = TrackInfo()
        val target = view ?: return info
        for (i in 0 until count) {
            val type = target.getString("track-list/$i/type") ?: continue
            val bean = TrackInfoBean()
            bean.trackId = target.getInt("track-list/$i/id") ?: (i + 1)
            bean.name = target.getString("track-list/$i/title")
            bean.language = target.getString("track-list/$i/lang")
            bean.selected = target.getFlag("track-list/$i/selected") ?: false
            bean.index = i
            bean.groupIndex = i
            val codec = target.getString("track-list/$i/codec").orEmpty()
            val image = target.getFlag("track-list/$i/image") ?: false
            bean.bitmapSubtitle = image
            // type 与 TrackInfoBean 全仓库约定一致（= C.TRACK_TYPE_*），
            // formatKey 直接存 TrackMemory 指纹，setTrack/restoreTracks 复用同一份。
            when (type) {
                "video" -> {
                    bean.type = TYPE_VIDEO
                    bean.formatKey = videoFingerprint(codec, image)
                    info.addVideo(bean)
                }

                "audio" -> {
                    bean.type = TYPE_AUDIO
                    bean.formatKey = TrackMemory.audioFingerprint(
                        bean.language,
                        codec,
                        target.getInt("track-list/$i/audio-channels") ?: 0,
                    )
                    info.addAudio(bean)
                }

                "sub" -> {
                    bean.type = TYPE_SUB
                    bean.formatKey = TrackMemory.textFingerprint(
                        bean.language,
                        bean.trackId.toString(),
                        bean.name,
                        codec,
                    )
                    info.addSubtitle(bean)
                }

                else -> Unit
            }
        }
        trackSnapshot = info
        return info
    }

    override fun setTrack(track: TrackInfoBean?) {
        val target = view ?: return
        if (track == null) {
            target.setProperty("aid", "no")
            target.setProperty("sid", "no")
            return
        }
        when (track.type) {
            TYPE_AUDIO -> target.setPropertyInt("aid", track.trackId)
            TYPE_SUB -> target.setPropertyInt("sid", track.trackId)
            TYPE_VIDEO -> target.setPropertyInt("vid", track.trackId)
            else -> return
        }
        if (track.type == TYPE_SUB) {
            TrackMemory.saveSubtitle(contentKey, track.formatKey)
        } else {
            TrackMemory.saveTrack(contentKey, track.type, track.formatKey)
        }
        trackParsedAt = 0L
    }

    override fun selectTrack(track: TrackInfoBean?) = setTrack(track)

    override fun setContentKey(key: String?) {
        contentKey = key ?: ""
    }

    /** 按 TrackMemory 恢复上次选择的音轨/视频轨/字幕轨（与 EXO 共用同一份记忆）。 */
    override fun restoreTracks() {
        if (!isInitialized()) {
            // 起播前 track-list 还不存在，记下来到 FILE_LOADED 再恢复
            restoreTracksPending = true
            return
        }
        restoreTracksPending = false
        val audio = TrackMemory.loadTrack(contentKey, TYPE_AUDIO)
        if (audio != null && applyByFingerprint(TYPE_AUDIO, audio)) {
            AppLog.i("echo-track-memory mpv restore audio fp=$audio")
        }
        val video = TrackMemory.loadTrack(contentKey, TYPE_VIDEO)
        if (video != null && applyByFingerprint(TYPE_VIDEO, video)) {
            AppLog.i("echo-track-memory mpv restore video fp=$video")
        }
        val text = TrackMemory.loadSubtitle(contentKey) ?: return
        if (TrackMemory.isSubtitleOff(text)) {
            // 用户上次明确关掉字幕：mpv 默认会挑一条内嵌字幕，必须显式关闭
            view?.setProperty("sid", "no")
            return
        }
        if (!TrackMemory.isSubtitleTrack(text)) return
        if (!applyByFingerprint(TYPE_SUB, text)) {
            AppLog.i("echo-track-memory mpv text miss, use default: $text")
            selectDefaultSubtitle()
        }
    }

    override fun loadDefaultSubtitleTrack() {
        if (!isInitialized()) return
        if (TrackMemory.loadSubtitle(contentKey) != null) return
        selectDefaultSubtitle()
    }

    override fun ensureSubtitleTrackSelected() {
        if (!isInitialized()) return
        val subtitles = getTrackInfo().subtitle
        if (subtitles.isEmpty()) return
        if (subtitles.any { it.selected }) return
        selectDefaultSubtitle()
    }

    private fun selectDefaultSubtitle() {
        val subtitles = getTrackInfo().subtitle
        if (subtitles.isEmpty()) return
        var target = subtitles[0]
        for (subtitle in subtitles) {
            if ("国语" == subtitle.language) { // i18n: keep(字幕语言匹配值)
                target = subtitle
                break
            }
        }
        setTrack(target)
    }

    override fun setInternalSubtitleDelay(milliseconds: Int) {
        subtitleDelayMs = milliseconds
        view?.setPropertyDouble("sub-delay", milliseconds / 1000.0)
    }

    /**
     * 本内核用 libass 自己画字幕，不产出 Media3 的 [androidx.media3.common.text.Cue]。
     *
     * 播放页据此不再叠一层 ExoSubtitleView、也不再挂 cue 监听（挂了也永远收不到回调，
     * 只会把样式刷到一个空视图上，表现为「改字幕颜色/字号没反应」）。
     */
    override val cueRenderSupported: Boolean get() = false

    /**
     * 把 KV 里的字幕样式落到 libass 参数上。
     *
     * 基准与 EXO 侧保持同一套：字号 = 长边 × 5.33% × 缩放百分比，
     * 底部留白 = 长边 × (8% + 位置百分比) × 0.3。这样两个内核切来切去字幕大小观感一致。
     *
     * 只写 `sub-color` 等通用属性，**不动 `sub-ass-override`**：ASS 字幕保留字幕组原始排版，
     * SRT/纯文本字幕照样吃这些属性，正好是用户想要的效果。
     */
    override fun refreshSubtitleStyle() {
        val target = view ?: return
        applySubtitleStyle(target)
    }

    private fun applySubtitleStyle(target: AvboxMpvView) {
        val style = runCatching { KV.get(KVKeys.SUBTITLE_TEXT_STYLE, 0) }.getOrDefault(0)
        target.setProperty("sub-color", if (style == 1) SUBTITLE_COLOR_PINK else SUBTITLE_COLOR_WHITE)
        target.setProperty("sub-border-color", SUBTITLE_COLOR_BORDER)
        target.setProperty("sub-back-color", SUBTITLE_COLOR_TRANSPARENT)

        // libass 的 `sub-font-size` / `sub-margin-y` 都是**相对 1080p 视口**的像素，libass 会按窗口自己缩放，
        // 所以这里不能再乘画面长边：否则横屏（长边 2340）字号会被放大到 2.17 倍（实测 270）。
        // 基准优先用用户已调好的 SUBTITLE_TEXT_SIZE（面板在非 cue 内核下写的就是这个 px 值），
        // 没设过才按视口高 5.33% 估一个（≈57，与 EXO 的 fractionalTextSize 0.0533 对齐）。
        val configuredPx = runCatching { KV.get(KVKeys.SUBTITLE_TEXT_SIZE, 0) }.getOrDefault(0)
        val basePx = if (configuredPx > 0) configuredPx.toFloat() else SUBTITLE_REFERENCE_HEIGHT * 0.0533f
        val scale = runCatching { KV.get(KVKeys.SUBTITLE_EXO_SCALE, 100) }.getOrDefault(100)
        val fontSize = (basePx * (scale.coerceIn(50, 200) / 100f)).toInt()
        target.setPropertyInt("sub-font-size", fontSize.coerceIn(20, 140))

        val position = runCatching { KV.get(KVKeys.SUBTITLE_EXO_POSITION, 0.0f) }.getOrDefault(0.0f)
        val margin = (SUBTITLE_REFERENCE_HEIGHT * (0.08f + position / 100f) * 0.30f).toInt()
        target.setPropertyInt("sub-margin-y", margin.coerceIn(0, 400))
        AppLog.i("echo-mpv-sub-style color=${if (style == 1) "pink" else "white"} size=$fontSize margin=${margin.coerceIn(0, 400)} base=$basePx")
    }

    private fun applyByFingerprint(type: Int, fingerprint: String): Boolean {
        val list = when (type) {
            TYPE_AUDIO -> getTrackInfo().audio
            TYPE_VIDEO -> getTrackInfo().video
            else -> getTrackInfo().subtitle
        }
        if (list.isEmpty()) return false
        val keys = list.map { it.formatKey ?: "" }
        val index = TrackMemory.pick(keys, fingerprint)
        if (index < 0) return false
        setTrack(list[index])
        return true
    }

    private fun videoFingerprint(codec: String, image: Boolean): String {
        val w = if (codedWidth > 0) codedWidth else videoWidth
        val h = if (codedHeight > 0) codedHeight else videoHeight
        return TrackMemory.videoFingerprint(if (image) "image" else codec, w, h)
    }

    override fun addExternalSubtitle(path: String, select: Boolean, title: String?) {
        val target = view ?: return
        val args = ArrayList<String>()
        args.add("sub-add")
        args.add(path)
        args.add(if (select) "select" else "auto")
        if (!title.isNullOrBlank()) args.add(title)
        target.command(*args.toTypedArray())
        AppLog.i("echo-mpv-sub-add:$path select=$select")
    }

    // ==================== 信息与统计 ====================

    override fun mediaInfo(): KernelMediaInfo {
        val tracks = if (isInitialized()) getTrackInfo() else TrackInfo()
        return KernelMediaInfo(
            // 信息面板「配置」行读它；不填会 fallback 成 Media3 文案（实际跑的是 libmpv）
            kernelName = com.github.avbox.osc.util.LanguageManager
                .localized(appContext).getString(com.github.avbox.osc.R.string.player_mpv),
            videoCodec = codecLabel(videoCodecName),
            width = videoWidth,
            height = videoHeight,
            frameRate = estimatedFps,
            videoBitrate = videoBitrate,
            videoExtra = listOfNotNull(
                pixelFormat.takeIf { it.isNotBlank() },
                primaries.takeIf { it.isNotBlank() },
            ).joinToString(" "),
            videoMimeType = mimeOf(videoCodecName),
            decoderName = videoDecoderName(),
            decodeKind = videoDecodeKind(),
            pixelFormat = pixelFormat,
            hdr = isPictureHdrSource(),
            audioCodec = codecLabel(audioCodecName),
            audioMimeType = mimeOf(audioCodecName),
            audioDecoderName = audioCodecName,
            audioDecodeKind = if (audioCodecName.isBlank()) PlayerDecodeKind.UNKNOWN else PlayerDecodeKind.SOFTWARE,
            audioChannels = audioChannels,
            sampleRate = audioSampleRate,
            audioBitrate = audioBitrate,
            audioRenderer = "audiotrack",
            tunneling = false,
            droppedFrames = droppedFrames(),
            rebufferCount = rebufferCount,
            measuredFrameRate = estimatedFps,
            hasVideo = tracks.video.isNotEmpty(),
            hasAudio = tracks.audio.isNotEmpty(),
        )
    }

    override fun selectedVideoMimeType(): String? = mimeOf(videoCodecName)

    override fun videoDecoderName(): String {
        if (hwdecCurrent.isBlank() || hwdecCurrent == "no") return videoCodecName
        return "mediacodec:${hwdecCurrent}"
    }

    override fun videoDecodeKind(): PlayerDecodeKind {
        if (hwdecCurrent.isBlank()) return PlayerDecodeKind.UNKNOWN
        return if (hwdecCurrent == "no") PlayerDecodeKind.SOFTWARE else PlayerDecodeKind.HARDWARE
    }

    override fun audioRendererName(): String? = "audiotrack"

    override fun droppedFrames(): Long = frameDropCount + decoderDropCount

    override fun rebufferCount(): Int = rebufferCount

    override fun measuredFrameRate(): Float = estimatedFps

    override fun isPictureHdrSource(): Boolean {
        if (sigPeak > 1.0) return true
        val primary = primaries.lowercase(Locale.US)
        val gammaName = gamma.lowercase(Locale.US)
        if (primary.contains("2020")) return true
        return gammaName.contains("pq") || gammaName.contains("hlg")
    }

    override val isTunnelingEnabled: Boolean
        get() = false

    /** libmpv 单例：不能并行起第二条内核做预加载。 */
    override val supportsParallelPreload: Boolean
        get() = false

    private fun codecLabel(name: String): String {
        if (name.isBlank()) return ""
        val lower = name.lowercase(Locale.US)
        return when {
            lower == "h264" || lower == "avc" -> "H.264"
            lower == "hevc" || lower == "h265" -> "H.265"
            lower == "av1" -> "AV1"
            lower == "vp9" -> "VP9"
            lower == "vp8" -> "VP8"
            lower.startsWith("mpeg4") -> "MPEG-4"
            lower.startsWith("aac") -> "AAC"
            lower.startsWith("ac3") || lower.startsWith("eac3") -> "AC3"
            lower.startsWith("dts") -> "DTS"
            lower.startsWith("flac") -> "FLAC"
            lower.startsWith("opus") -> "Opus"
            lower.startsWith("mp3") -> "MP3"
            else -> name.uppercase(Locale.US)
        }
    }

    private fun mimeOf(name: String): String? {
        if (name.isBlank()) return null
        return when (name.lowercase(Locale.US)) {
            "h264", "avc" -> "video/avc"
            "hevc", "h265" -> "video/hevc"
            "av1" -> "video/av01"
            "vp9" -> "video/x-vnd.on2.vp9"
            "vp8" -> "video/x-vnd.on2.vp8"
            "mpeg4" -> "video/mp4v-es"
            "aac" -> "audio/mp4a-latm"
            "ac3" -> "audio/ac3"
            "eac3" -> "audio/eac3"
            "dts" -> "audio/vnd.dts"
            "flac" -> "audio/flac"
            "opus" -> "audio/opus"
            "mp3" -> "audio/mpeg"
            else -> if (name.contains("/")) name else null
        }
    }

    // ==================== 错误自省 ====================

    override fun lastErrorKind(): Int = errKind

    override fun lastErrorTrackKind(): Int = errTrackKind

    override fun lastErrorFormatId(): String? = errCodeName

    override fun lastErrorCodeName(): String? = errCodeName

    override fun lastErrorHttpStatus(): Int = errHttpStatus

    override fun lastErrorExceedsDecodeCapability(): Boolean = errExceedsCapability

    override fun lastErrorTenBitFormat(): Boolean = errTenBit

    private fun clearError() {
        errKind = KernelError.KIND_UNKNOWN
        errTrackKind = KernelError.TRACK_UNKNOWN
        errHttpStatus = 0
        errCodeName = null
        errTenBit = false
        errExceedsCapability = false
        recentErrorLogs.clear()
    }

    // ==================== 缓存与特效 ====================

    override fun setUseDiskCache(enabled: Boolean) {
        // 与 EXO 同口径：引擎的启用标志还要过「边下边存」(PLAY_CACHE) 这道用户开关，
        // 否则引擎恒传 true 会让 mpv 的 cache-on-disk 无视设置页一直开着。
        diskCacheEnabled = enabled && runCatching { KV.get(KVKeys.PLAY_CACHE, false) }.getOrDefault(false)
        val target = view ?: return
        if (!target.isInitialized) return
        applyDiskCache(target)
    }

    // ==================== mpv 回调 ====================

    override fun onMpvProperty(name: String, value: Any?) {
        runOnMain {
            pumpPictureSync()
            when (name) {
                "time-pos" -> (value as? Double)?.let {
                    if (!(eofReached && it <= 0.0)) positionMs = (it * 1000).toLong()
                    if (!renderingStarted && it > 0.0 && awaitingPrepared.not()) notifyRenderingStart()
                }

                "duration" -> (value as? Double)?.let { durationMs = (it * 1000).toLong() }
                "demuxer-cache-time" -> (value as? Double)?.let {
                    cacheTimeMs = (it * 1000).toLong()
                }

                "cache-buffering-state" -> (value as? Double)?.let {
                    bufferingPercent = it.toInt().coerceIn(0, 100)
                }

                "cache-speed" -> (value as? Double)?.let { tcpSpeedValue = it.toLong() }
                "dwidth" -> (value as? Long)?.let { pendingVideoWidth = it.toInt(); applyPendingVideoSize() }
                "dheight" -> (value as? Long)?.let { pendingVideoHeight = it.toInt(); applyPendingVideoSize() }
                "video-params/w" -> (value as? Long)?.let { codedWidth = it.toInt() }
                "video-params/h" -> (value as? Long)?.let { codedHeight = it.toInt() }
                "video-params/aspect" -> (value as? Double)?.let { videoAspect = it }
                "video-params/rotate" -> (value as? Long)?.let {
                    videoRotation = ((it.toInt() % 360) + 360) % 360
                    if (videoRotation != 0) {
                        playerEventListener?.onInfo(MEDIA_INFO_VIDEO_ROTATION_CHANGED, videoRotation)
                    }
                }

                "video-params/pixelformat" -> (value as? String)?.let {
                    pixelFormat = it
                    if (it.contains("10") || it.contains("12") || it.startsWith("p0")) errTenBit = true
                }

                "video-params/primaries" -> (value as? String)?.let { primaries = it }
                "video-params/gamma" -> (value as? String)?.let { gamma = it }
                "video-params/sig-peak" -> (value as? Double)?.let { sigPeak = it }
                "video-codec" -> (value as? String)?.let { videoCodecName = cleanCodec(it) }
                "video-format" -> (value as? String)?.let { if (pixelFormat.isBlank()) pixelFormat = it }
                "video-bitrate" -> (value as? Double)?.let { videoBitrate = it.toLong() }
                "estimated-vf-fps" -> (value as? Double)?.let { estimatedFps = it.toFloat() }
                "frame-drop-count" -> (value as? Long)?.let { frameDropCount = it }
                "decoder-frame-drop-count" -> (value as? Long)?.let { decoderDropCount = it }
                "hwdec-current" -> (value as? String)?.let {
                    hwdecCurrent = it
                    notifyCodecObserver()
                }

                "audio-codec-name" -> (value as? String)?.let { audioCodecName = cleanCodec(it) }
                "audio-params/channel-count" -> (value as? Long)?.let { audioChannels = it.toInt() }
                "audio-params/samplerate" -> (value as? Long)?.let { audioSampleRate = it.toInt() }
                "audio-bitrate" -> (value as? Double)?.let { audioBitrate = it.toLong() }
                "speed" -> (value as? Double)?.let { speedValue = it.toFloat() }
                "volume" -> (value as? Double)?.let { volumeValue = (it / 100.0).toFloat() }
                "paused-for-cache" -> onBufferingChanged(value as? Boolean == true)
                "eof-reached" -> eofReached = value as? Boolean == true
                "vo-configured" -> if (value as? Boolean == true && awaitingPrepared.not()) notifyRenderingStart()
                "track-list/count" -> trackParsedAt = 0L
                "vid", "aid", "sid", "secondary-sid" -> trackParsedAt = 0L
                "sub-delay" -> (value as? Double)?.let { subtitleDelayMs = (it * 1000).toInt() }
                else -> Unit
            }
        }
    }

    override fun onMpvEvent(eventId: Int) {
        runOnMain {
            when (eventId) {
                MpvEvent.MPV_EVENT_FILE_LOADED -> onFileLoaded()
                MpvEvent.MPV_EVENT_VIDEO_RECONFIG -> onVideoReconfig()
                MpvEvent.MPV_EVENT_END_FILE -> onEndFile()
                else -> Unit
            }
        }
    }

    override fun onSurfaceReady() {
        runOnMain {
            if (released) return@runOnMain
            if (loadRequested && !awaitingPrepared) loadPending()
        }
    }

    /**
     * mpv 的错误只走日志（`MPV_EVENT_END_FILE` 不带 reason 文本）。
     * 这里抓 warn/error 级别里的 HTTP 状态与解码关键字，供重试阶梯复用 EXO 同一套判据。
     */
    override fun onMpvLog(prefix: String, level: Int, text: String) {
        // mpv 级别越小越严重（fatal=10 / error=20 / warn=30），这里要保留 warn 及更严重的消息。
        if (level > MPV_LOG_LEVEL_WARN) return
        val line = "$prefix: $text"
        runOnMain { classifyError(line) }
    }

    private fun classifyError(line: String) {
        recentErrorLogs.addLast(line)
        while (recentErrorLogs.size > 12) recentErrorLogs.removeFirst()
        AppLog.w("echo-mpv", line)

        maybeRecoverVo(line)

        Regex("""HTTP error (\d{3})""").find(line)?.let {
            errHttpStatus = it.groupValues[1].toIntOrNull() ?: 0
            if (errKind == KernelError.KIND_UNKNOWN) errKind = KernelError.KIND_NETWORK
        }
        Regex("""(4\d{2}|5\d{2}) (Bad Request|Forbidden|Not Found|Forbidden|Too Many Requests|Internal)""")
            .find(line)?.let {
                errHttpStatus = it.groupValues[1].toIntOrNull() ?: errHttpStatus
                errKind = KernelError.KIND_NETWORK
            }

        val lower = line.lowercase(Locale.US)
        if (lower.contains("certificate") || lower.contains("tls") || lower.contains("ssl")) {
            errKind = KernelError.KIND_NETWORK
            errCodeName = "TLS"
        }
        if (lower.contains("failed to open") || lower.contains("could not open") ||
            lower.contains("connection refused") || lower.contains("connection reset") ||
            lower.contains("timed out") || lower.contains("name or service not known") ||
            lower.contains("no route to host")
        ) {
            errKind = KernelError.KIND_NETWORK
        }
        if (lower.contains("could not open codec") || lower.contains("could not find codec") ||
            lower.contains("no video decoder") || lower.contains("failed to initialize a decoder") ||
            lower.contains("error parsing") || lower.contains("invalid data found") ||
            lower.contains("hardware accelerator") || lower.contains("mediacodec")
        ) {
            errKind = KernelError.KIND_DECODE
            errCodeName = errCodeName ?: "DECODER"
            if (lower.contains("hardware") || lower.contains("mediacodec")) {
                errExceedsCapability = true
            }
            if (lower.contains("10 bit") || lower.contains("10bit") || lower.contains("p010")) {
                errTenBit = true
            }
        }
        if (lower.contains("audio") || line.startsWith("ad:") || line.startsWith("af:")) {
            if (errKind == KernelError.KIND_DECODE) errTrackKind = KernelError.TRACK_AUDIO
        }
        if (lower.contains("video") || line.startsWith("vd:") || line.startsWith("vf:")) {
            if (errKind == KernelError.KIND_DECODE) errTrackKind = KernelError.TRACK_VIDEO
        }
    }

    /** VO 初始化失败的自愈冷却：避免 mpv 连刷同一错误时反复重建 VO。 */
    private var voRecoverAt = 0L

    /**
     * VO 在空 surface 上初始化失败（`Missing surface pointer` / `Error opening/initializing the VO window`）
     * 后 mpv 不会自动重试，当次播放永久有声无画。这里重挂 surface 并把 vo 置 null→gpu 逼它重建 VO；
     * surface 此刻已就绪，重建即出画，不重新 loadfile、不丢进度。
     */
    private fun maybeRecoverVo(line: String) {
        val lower = line.lowercase(Locale.US)
        if (!lower.contains("missing surface pointer") &&
            !lower.contains("error opening/initializing the vo window")
        ) return
        val now = System.currentTimeMillis()
        if (now - voRecoverAt < VO_RECOVER_COOLDOWN_MS) return
        voRecoverAt = now
        val target = view ?: return
        if (!target.isInitialized) return
        val attached = target.ensureSurfaceAttached(force = true)
        AppLog.i("echo-mpv-vo-recover attached=$attached")
        if (!attached) {
            // surface 真不在：此时弹 vo 只会再空初始化一次；等 surfaceCreated 恢复即可。
            target.markSurfaceDetached()
            return
        }
        target.setProperty("vo", "null")
        target.setProperty("vo", MpvOptions.VO)
        target.syncSurfaceSize("vo-recover")
    }

    private fun onFileLoaded() {
        // 新文件已就绪：此前 stop/reset 遗留的“待吞掉一次 END_FILE”意图作废
        stopRequested = false
        if (!awaitingPrepared) {
            // 换集复用同一实例时也会走到这里：刷新轨道/尺寸快照
            trackParsedAt = 0L
            onVideoReconfig()
            return
        }
        awaitingPrepared = false
        onVideoReconfig()
        trackParsedAt = 0L
        stateMachine.onPrepared()
        playerEventListener?.onPrepared()
        AppLog.i("echo-kernel:mpv-file-loaded")        // 画面预设不依赖尺寸，此刻即可应用；Anime4K 依赖真实像素尺寸，等 onVideoSize 再挂
        view?.let { applyPictureProfile(it) }
        notifyCodecObserver()
        val tracks = getTrackInfo()
        AppLog.i("echo-mpv-tracks audio=${tracks.audio.size} video=${tracks.video.size} sub=${tracks.subtitle.size} selSub=${tracks.subtitle.count { it.selected }}")
        if (restoreTracksPending || contentKey.isNotBlank()) restoreTracks()
        if (pendingHeaders != null) applyHeaders(pendingHeaders)
        if (subtitleDelayMs != 0) view?.setPropertyDouble("sub-delay", subtitleDelayMs / 1000.0)
        if (!renderingStarted) notifyRenderingStart()
    }

    private fun notifyRenderingStart() {
        if (renderingStarted) return
        renderingStarted = true
        stateMachine.onRenderingStart()
        playerEventListener?.onInfo(MEDIA_INFO_RENDERING_START, 0)
        AppLog.i("echo-kernel:mpv-first-frame")
        logGeometry("first-frame")
    }

    private fun applyPictureTuning() {
        val target = view ?: return
        val manual = com.github.avbox.osc.player.effect.anime4k.Anime4kSettings.manualActive()
        val auto = com.github.avbox.osc.player.effect.anime4k.Anime4kSettings.autoEnabled()
        MpvAnime4k.apply(target, manual || auto, videoWidth, videoHeight)
        applyPictureProfile(target)
        // 字号按画面长边折算，必须等视图测完尺寸；和画面预设同一时机下发最省一次往返
        applySubtitleStyle(target)
    }

    /**
     * 面板改了 Anime4K 档位/模式/去模糊时，EXO 侧靠 `Anime4kChainProgram` 每帧读
     * `Anime4kStatus.takeChainSync()` 重建链；mpv 侧没有 Effect 链，必须在这里消费同一个信号，
     * 否则「播放中切档位」要等换集才生效。
     */
    private fun pumpPictureSync() {
        if (!com.github.avbox.osc.player.effect.anime4k.Anime4kStatus.takeChainSync()) return
        if (videoWidth <= 0 || videoHeight <= 0) return
        applyPictureTuning()
        AppLog.i("echo-anime4k mpv sync: size ${videoWidth}x$videoHeight")
    }

    /** 画面预设 → mpv 的视频均衡器属性（EXO 侧走 GL Effect 链，这里等价映射）。 */
    private fun applyPictureProfile(target: AvboxMpvView) {
        val profile = runCatching { com.github.avbox.osc.player.effect.PictureEffects.custom }.getOrNull()
            ?: return
        target.setPropertyInt("saturation", ((profile.saturation - 1f) * 100).toInt().coerceIn(-100, 100))
        target.setPropertyInt("contrast", ((profile.contrast - 1f) * 100).toInt().coerceIn(-100, 100))
        target.setPropertyInt("brightness", (profile.brightness * 100).toInt().coerceIn(-100, 100))
        target.setPropertyInt("gamma", ((profile.gamma - 1f) * 100).toInt().coerceIn(-100, 100))
        target.setPropertyInt("hue", profile.hue.toInt().coerceIn(-100, 100))
    }

    private fun onVideoReconfig() {
        val w = view?.getInt("dwidth") ?: 0
        val h = view?.getInt("dheight") ?: 0
        if (w > 0) pendingVideoWidth = w
        if (h > 0) pendingVideoHeight = h
        applyPendingVideoSize()
    }

    /** dwidth/dheight 凑齐才下发：半截值（如 960x旧高）会让面板显示残留分辨率、Anime4K 按旧值误判。 */
    private fun applyPendingVideoSize() {
        if (pendingVideoWidth > 0 && pendingVideoHeight > 0) {
            onVideoSize(pendingVideoWidth, pendingVideoHeight)
        }
    }

    private fun onVideoSize(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        if (width == videoWidth && height == videoHeight) return
        videoWidth = width
        videoHeight = height
        playerEventListener?.onVideoSizeChanged(width, height)
        // FILE_LOADED 那一刻 dwidth/dheight 往往还是 0，增强链会因“尺寸未命中”被跳过；
        // 等真正拿到视频像素尺寸再应用一次，保证 Anime4K 与画面预设都能落地。
        // 尺寸每次变化都要重算（HLS 清晰度自适应会 960→3840）：Anime4K 自动策略按新
        // 分辨率可能不再命中，链必须跟着撤，否则低清时挂上的链会一直留在 4K 片上。
        applyPictureTuning()
        logGeometry("video-size")
    }

    /**
     * 画面几何探针：把「视图实际尺寸/屏幕位置」与「mpv 认定的视频区矩形」一起打出来。
     *
     * 排查画面不居中/被裁时看 `osd=` 后的 margin：mpv 自己的左/右/上/下边距是多少，
     * 才能区分「surface 尺寸不对」还是「视频在 surface 内被对齐到一边」。
     */
    fun logGeometry(stage: String) {
        val v = view ?: return
        val loc = IntArray(2)
        runCatching { v.getLocationOnScreen(loc) }
        AppLog.i(
            "echo-mpv-geom[$stage] view=${v.width}x${v.height}@${loc[0]},${loc[1]}" +
                " osd=${v.getInt("osd-dimensions/w")}x${v.getInt("osd-dimensions/h")}" +
                " margin(l=${v.getInt("osd-dimensions/ml")} r=${v.getInt("osd-dimensions/mr")}" +
                " t=${v.getInt("osd-dimensions/mt")} b=${v.getInt("osd-dimensions/mb")})" +
                " align=${v.getDouble("video-align-x")}/${v.getDouble("video-align-y")}" +
                " pan=${v.getDouble("video-pan-x")}/${v.getDouble("video-pan-y")}" +
                " scale=${v.getDouble("video-scale-x")}/${v.getDouble("video-scale-y")}" +
                " panscan=${v.getDouble("panscan")} aspect=${v.getString("video-aspect-override")}" +
                " zoom=${v.getDouble("video-zoom")} rotate=${v.getInt("video-rotate")}" +
                " dw=${videoWidth}x$videoHeight vo=${v.getString("current-vo")}",
        )
    }

    private fun onBufferingChanged(buffering: Boolean) {
        if (buffering == lastPausedForCache) return
        lastPausedForCache = buffering
        if (buffering) {
            rebufferCount++
            stateMachine.onBufferingStart()
            playerEventListener?.onInfo(MEDIA_INFO_BUFFERING_START, bufferedPercentage)
        } else {
            stateMachine.onBufferingEnd(isPlaying)
            playerEventListener?.onInfo(MEDIA_INFO_BUFFERING_END, bufferedPercentage)
        }
    }

    private fun onEndFile() {
        if (stopRequested) {
            val withinWindow = System.currentTimeMillis() - stopRequestedAt <= STOP_ACK_WINDOW_MS
            stopRequested = false
            // 我们自己 stop()/reset() 引发的结束，不是播放失败；
            // 超出窗口说明这不是那次 stop 的回执，按真实结束/失败继续处理。
            if (withinWindow) return
        }
        if (awaitingPrepared) {
            awaitingPrepared = false
            classifyEndFileFailure()
            stateMachine.onError()
            playerEventListener?.onError()
            return
        }
        if (eofReached) {
            if (looping) return
            stateMachine.onCompletion()
            playerEventListener?.onCompletion()
            return
        }
        classifyEndFileFailure()
        stateMachine.onError()
        playerEventListener?.onError()
    }

    /** END_FILE 不带原因：用刚才抓到的日志归一化错误分类；无日志则按网络错误处理。 */
    private fun classifyEndFileFailure() {
        if (errKind == KernelError.KIND_UNKNOWN) {
            errKind = KernelError.KIND_NETWORK
            errCodeName = errCodeName ?: "EOF"
        }
        AppLog.e(
            "echo-mpv-end-file kind=$errKind track=$errTrackKind http=$errHttpStatus" +
                " code=$errCodeName last=${recentErrorLogs.lastOrNull() ?: "-"}",
        )
    }

    private fun notifyCodecObserver() {
        val observer = codecObserver ?: return
        if (hwdecCurrent.isBlank() && videoCodecName.isBlank()) return
        observer.onCodecInitialized(videoDecoderName(), videoDecodeKind())
    }

    private fun isInitialized(): Boolean = view?.isInitialized == true

    private fun runOnMain(block: () -> Unit) {
        if (released) return
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post {
            if (!released) block()
        }
    }

    private fun cleanCodec(raw: String): String {
        // mpv 形如 "h264 (High)" / "hevc (Main 10)"，保留主名与 profile 供像素格式判定
        return raw.trim()
    }

    private fun bufferedPercentReset() {
        bufferingPercent = 0
    }

    /** 供播放页清帧/离场时调用：SurfaceView 不会自己"退场"，必须显式隐藏。 */
    fun hideSurface() {
        view?.hideSurface()
    }

    fun showSurface() {
        view?.showSurface()
    }

    /**
     * 画中画状态（宿主在 onPictureInPictureModeChanged 里告知）。
     * PiP 下表面尺寸不再上报，避免「小视口 + 全屏缓冲区」的双重缩放。
     */
    fun setPipMode(active: Boolean) {
        view?.pipMode = active
        AppLog.i("echo-mpv-pip-mode active=$active")
    }

    fun kernelPlayback(): KernelPlayback = when (stateMachine.currentState) {
        PlayState.IDLE -> KernelPlayback.IDLE
        PlayState.BUFFERING -> KernelPlayback.BUFFERING
        PlayState.COMPLETED -> KernelPlayback.ENDED
        else -> KernelPlayback.READY
    }

    /** 播完/切集后清掉 EP 级别的临时状态，但保留轨道记忆。 */
    fun onEpisodeSwitched() {
        trackParsedAt = 0L
        renderingStarted = false
        eofReached = false
        clearError()
    }

    companion object {

        /** 轨道类型与 `TrackInfoBean.type` 全仓库约定一致（= androidx.media3 C.TRACK_TYPE_*）。 */
        const val TYPE_AUDIO = 1

        const val TYPE_VIDEO = 2

        const val TYPE_SUB = 3

        // 数值本体在 ScreenScale（player.host），与 BasePlayerView 的 SCREEN_SCALE_* 同源
        const val SCREEN_SCALE_DEFAULT = ScreenScale.DEFAULT
        const val SCREEN_SCALE_16_9 = ScreenScale.RATIO_16_9
        const val SCREEN_SCALE_4_3 = ScreenScale.RATIO_4_3
        const val SCREEN_SCALE_MATCH_PARENT = ScreenScale.MATCH_PARENT
        const val SCREEN_SCALE_ORIGINAL = ScreenScale.ORIGINAL
        const val SCREEN_SCALE_CENTER_CROP = ScreenScale.CENTER_CROP

        /** mpv 日志级别（与 mpv_client_api 的 MPV_LOG_LEVEL_* 对齐）。 */
        private const val MPV_LOG_LEVEL_WARN = 30

        /** 主动 stop 后等待其 END_FILE 回执的时间窗；超时则视为该 stop 没有产生 END_FILE。 */
        private const val STOP_ACK_WINDOW_MS = 3000L

        /** VO 初始化失败自愈的冷却窗口：mpv 会对同一失败连刷多条日志，只重建一次。 */
        private const val VO_RECOVER_COOLDOWN_MS = 3000L

        /** 字幕配色，取值与播放设置里的「字幕样式」一一对应（白 / 粉）。 */
        private const val SUBTITLE_COLOR_WHITE = "#FFFFFF"
        private const val SUBTITLE_COLOR_PINK = "#FFB6C1"
        private const val SUBTITLE_COLOR_BORDER = "#000000"
        private const val SUBTITLE_COLOR_TRANSPARENT = "#00000000"

        /** libass 字幕尺寸/边距的参考视口高度：mpv 的 sub-* 属性都按这个基准缩放。 */
        private const val SUBTITLE_REFERENCE_HEIGHT = 1080
    }
}
