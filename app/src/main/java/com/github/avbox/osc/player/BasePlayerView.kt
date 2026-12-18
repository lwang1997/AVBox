package com.github.avbox.osc.player

import android.app.Activity
import android.content.Context
import android.content.res.AssetFileDescriptor
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Parcelable
import android.view.Gravity
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import com.github.avbox.osc.player.core.KernelPlayer
import com.github.avbox.osc.player.core.KernelPlayerBase
import com.github.avbox.osc.player.core.TrackInfoBean
import com.github.avbox.osc.player.core.VideoCodecObserver
import com.github.avbox.osc.player.host.EngineSurfaceRenderViewFactory
import com.github.avbox.osc.player.host.EngineTextureRenderViewFactory
import com.github.avbox.osc.player.host.PlayerRenderView
import com.github.avbox.osc.player.host.PlayerRenderViewFactory
import com.github.avbox.osc.player.host.ScreenScale
import com.github.avbox.osc.player.host.PlayerAudioFocus
import com.github.avbox.osc.player.host.AudioFocusTarget
import com.github.avbox.osc.player.core.PlayState
import com.github.avbox.osc.player.state.ScreenMode
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.PlayerUtils
import kotlin.jvm.Volatile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch

open class BasePlayerView @JvmOverloads constructor(
    context: Context,
    attrs: android.util.AttributeSet? = null,
    defStyleAttr: Int = 0,
) : FrameLayout(context, attrs, defStyleAttr) {

    interface ProgressSink {
        fun saveProgress(url: String?, progress: Long)

        suspend fun getSavedProgress(url: String?): Long
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var startPlaySeq = 0

    protected var kernelPlayer: KernelPlayer? = null

    protected var progressSinkRef: ProgressSink? = null

    protected val playerFrame: FrameLayout = FrameLayout(context)

    protected var activeRenderView: PlayerRenderView? = null

    /** 当前播放地址。声明在 [renderFactory] 之前：工厂初始化时要按内核判据分支。 */
    protected var playUrl: String? = null

    /**
     * 本次播放实际生效的播放器实现 id（`playerCfg.pl`，由 [KernelConfigApplier] 在每次起播前注入）。
     *
     * 负数 = 尚未注入，内核判据回落到全局 `play_type`。单集/单片可以覆盖全局选择，
     * 所以判据必须读这个值，不能只读 KV，否则「更多 → 播放器」里选 libmpv 后仍走 Media3。
     */
    @Volatile
    protected var kernelPlayType: Int = -1

    /**
     * 配置声明的渲染工厂（`playerCfg.pr`，由 [KernelConfigApplier] 注入）。
     *
     * 必须单独存：`initPlayer()` 会按内核判据重算一次工厂，若直接读全局 `play_render`
     * 就会把单片配置 `pr` 冲掉；若沿用旧工厂又会因内核换了而视图错配（mpv ↔ EXO 黑屏）。
     */
    protected var requestedRenderFactory: PlayerRenderViewFactory? = null

    protected var renderFactory: PlayerRenderViewFactory = buildRenderFactory()

    /**
     * 渲染视图工厂与内核**必须**同一判据。
     *
     * 两者错配（内核是 mpv、视图却是 EngineSurfaceRenderView）表现为整块黑屏：
     * mpv 只往自己的 Surface 出画，别人的视图永远等不到一帧。
     */
    private fun buildRenderFactory(): PlayerRenderViewFactory {
        if (usesMpvKernel()) return com.github.avbox.osc.player.mpv.MpvRenderViewFactory.create()
        requestedRenderFactory?.let { return it }
        return if (com.github.avbox.osc.util.KV.get(com.github.avbox.osc.util.KVKeys.PLAY_RENDER, 1) == 1) {
            EngineSurfaceRenderViewFactory.create()
        } else {
            EngineTextureRenderViewFactory.create()
        }
    }

    /** 本次播放是否走 libmpv 内核（片源硬限制与 so 可用性都在 [MpvKernel.shouldUseMpv] 里判）。 */
    protected open fun usesMpvKernel(): Boolean =
        com.github.avbox.osc.player.mpv.MpvKernel.shouldUseMpv(playUrl, kernelPlayType)

    /** 注入本次播放生效的播放器实现 id；返回与上一次相比是否发生了变化。 */
    open fun setKernelPlayType(playType: Int): Boolean {
        val changed = kernelPlayType != playType
        kernelPlayType = playType
        return changed
    }

    protected var currentScaleType = SCREEN_SCALE_DEFAULT

    protected var videoSizePx = intArrayOf(0, 0)

    @Volatile
    protected var contentGeneration = 0

    protected var progressRecordKey: String? = null

    protected var requestHeaders: Map<String, String>? = null

    protected var playbackPosition = 0L

    private val zeroStartKeys = LinkedHashSet<String>()

    private var lastReportedPlayState = PlayState.IDLE

    private val _playStateFlow = MutableSharedFlow<PlayState>(extraBufferCapacity = PLAY_STATE_FLOW_BUFFER)

    val playStateFlow: SharedFlow<PlayState> = _playStateFlow

    protected var playerStateCode = PLAYER_NORMAL

    protected var enableAudioFocus = true

    private var audioFocusHelper: PlayerAudioFocus? = null

    private val audioFocusTarget = object : AudioFocusTarget {
        override fun isPlaybackPlaying(): Boolean = isPlaying

        override fun isPlaybackMuted(): Boolean = false

        override fun startPlayback() {
            start()
        }

        override fun pausePlayback() {
            pause()
        }

        override fun setPlaybackVolume(volume: Float) {
            kernelPlayer?.setVolume(volume, volume)
        }
    }

    init {
        playerFrame.setBackgroundColor(Color.BLACK)
        addView(
            playerFrame,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT),
        )
        enableAudioFocus = true
    }

    /**
     * 「调用方想播放」的意图标记。
     *
     * mpv 的起播契约是 `loadfile(pause=true)` 先停在首帧、等 prepared 后解除
     * （见 `MpvKernelPlayer.loadPending`）；EXO 则是 `engine.prepare()` 内部自动播，
     * 所以 EXO 时代 prepare 之后**没有任何人**再调 start()。mpv 接入后这成了
     * 契约错位：UI 显示播放中、内核停在第一帧，用户点一下播放键才动。
     * 这里记住播放意图，prepared 到达时补一次 [startInPlaybackState]。
     */
    private var autoStartOnPrepared = false

    open fun start() {
        if (isInIdleState() || isInStartAbortState()) {
            autoStartOnPrepared = startPlay()
            return
        }
        autoStartOnPrepared = false
        startInPlaybackState()
    }

    protected open fun startPlay(): Boolean {
        if (showNetWarning()) {
            kernelPlayer?.abortStart()
            dispatchPlayState(PlayState.START_ABORT)
            return false
        }
        if (enableAudioFocus) {
            ensureAudioFocusHelper()
            audioFocusHelper?.onNewPlayback()
        }
        kernelPlayer?.release()
        kernelPlayer = null
        initPlayer()
        addDisplay()
        val sink = progressSinkRef
        val key = progressKey()
        if (sink == null) {
            applyStartPosition(key, null)
            startPrepare(false)
            return true
        }
        val seq = ++startPlaySeq
        scope.launch {
            val saved = sink.getSavedProgress(key)
            if (seq != startPlaySeq) return@launch
            applyStartPosition(key, saved)
            startPrepare(false)
        }
        return true
    }

    private fun applyStartPosition(key: String?, saved: Long?) {
        if (saved != null) playbackPosition = saved
        if (ZeroStartGate.consume(zeroStartKeys, key)) {
            playbackPosition = 0
            AppLog.i("echo-zero-start apply key=" + key)
        }
    }

    protected open fun showNetWarning(): Boolean = false

    internal var videoCodecObserver: VideoCodecObserver? = null

    protected open fun initPlayer() {
        // 播放地址可能本轮才设入，工厂要按同一判据重算，
        // 否则会沿用上一轮内核的视图类型（mpv ↔ EXO 切换时就是这里黑屏）。
        renderFactory = buildRenderFactory()
        val player = createPlayer()
        player.setVideoCodecObserver(videoCodecObserver)
        player.playerEventListener = kernelEventListener
        kernelPlayer = player
        setInitOptions()
        player.initPlayer()
        setOptions()
    }

    /** 内核由 `play_type` 决定（[com.github.avbox.osc.player.thirdparty.PlayerCatalog] 里的条目）。 */
    protected open fun createPlayer(): KernelPlayer =
        if (usesMpvKernel()) {
            com.github.avbox.osc.player.mpv.MpvKernelPlayer(context)
        } else {
            ExoPlayer(context)
        }

    protected open fun setInitOptions() = Unit

    protected open fun setOptions() {
        kernelPlayer?.setLooping(false)
        kernelPlayer?.setVolume(1.0f, 1.0f)
    }

    open fun prewarmKernel() {
        if (kernelPlayer != null) return
        ensureAudioFocusHelper()
        initPlayer()
        addDisplay()
    }

    private fun ensureAudioFocusHelper() {
        if (enableAudioFocus && audioFocusHelper == null) {
            audioFocusHelper = PlayerAudioFocus(context, audioFocusTarget)
        }
    }

    protected open fun addDisplay() {
        activeRenderView?.let { render ->
            playerFrame.removeView(render.getView())
            kernelPlayer?.detachVideoSurface()
            render.release()
        }
        val render = renderFactory.createRenderView(context)
        kernelPlayer?.let { render.attachToPlayer(it) }
        activeRenderView = render
        playerFrame.addView(
            render.getView(),
            0,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, Gravity.CENTER),
        )
        render.getView().addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            notifyVideoRect()
        }
        render.getView().post { notifyVideoRect() }
    }

    protected fun startPrepare(reset: Boolean) {
        startPrepare(reset, false)
    }

    protected fun startPrepare(reset: Boolean, rebindRenderView: Boolean) {
        if (reset) {
            kernelPlayer?.reset()
            setOptions()
            if (rebindRenderView) {
                kernelPlayer?.let { player -> activeRenderView?.attachToPlayer(player) }
            }
        }
        if (prepareDataSource()) {
            kernelPlayer?.let { player ->
                player.setStartPosition(playbackPosition)
                player.prepareAsync()
            }
            reportPlayState()
            setPlayerState(PLAYER_NORMAL)
        }
    }

    protected open fun prepareDataSource(): Boolean {
        val url = playUrl
        if (!url.isNullOrEmpty()) {
            kernelPlayer?.setDataSource(url, requestHeaders)
            return true
        }
        return false
    }

    protected fun startInPlaybackState() {
        if (kernelPlayer?.start() != true) return
        reportPlayState()
        if (!isMute()) {
            audioFocusHelper?.requestFocus()
        }
    }

    open fun pause() {
        // 用户主动暂停：即便随后还有一次 prepared（如换线重试），也不要自动恢复播放
        autoStartOnPrepared = false
        if (kernelPlayer?.pause() != true) return
        reportPlayState()
        if (!isMute()) {
            audioFocusHelper?.abandonFocus()
        }
    }

    open fun resume() {
        if (isInPlaybackState() && kernelPlayer?.isPlaying == false) {
            resumePlay()
        }
    }

    private fun resumePlay() {
        if (kernelPlayer?.start() != true) return
        reportPlayState()
        if (!isMute()) {
            audioFocusHelper?.requestFocus()
        }
    }

    open fun stopPlaybackKeepPlayer() {
        autoStartOnPrepared = false
        if (kernelPlayer?.stop() != true) return
        reportPlayState()
    }

    open fun saveCurrentProgress() {
        saveProgress()
    }

    open fun release() {
        autoStartOnPrepared = false
        val hadActiveState = lastReportedPlayState != PlayState.IDLE
        if (hadActiveState) captureLivePosition()
        audioFocusHelper?.abandonFocus()
        audioFocusHelper = null
        kernelPlayer?.release()
        kernelPlayer = null
        if (hadActiveState) {
            activeRenderView?.let { render ->
                playerFrame.removeView(render.getView())
                render.release()
            }
            activeRenderView = null
            saveProgress()
            playbackPosition = 0
            reportPlayState()
        }
        // release 后内核已置空，state 归 IDLE；确保常亮位被清掉（不依赖上面的条件分支）
        syncKeepScreenOn(PlayState.IDLE)
        videoSizePx[0] = 0
        videoSizePx[1] = 0
    }

    protected fun saveProgress() {
        val sink = progressSinkRef ?: return
        captureLivePosition()
        if (playbackPosition > 0) {
            AppLog.d("AppPlayerView", "saveProgress: " + playbackPosition)
            sink.saveProgress(progressKey(), playbackPosition)
        }
    }

    private fun captureLivePosition() {
        if (!isInPlaybackState()) return
        val live = kernelPlayer?.currentPosition ?: 0L
        if (live > 0) playbackPosition = live
    }

    open fun resumePositionForReplay(fallback: Long): Long {
        if (isInPlaybackState()) {
            val live = kernelPlayer?.currentPosition ?: 0L
            if (live > 0) return live
        }
        if (playbackPosition > 0) return playbackPosition
        return fallback
    }

    protected fun progressKey(): String? = progressRecordKey ?: playUrl

    protected fun isInPlaybackState(): Boolean =
        kernelPlayer?.playState?.isInPlaybackState == true

    protected fun isInIdleState(): Boolean =
        (kernelPlayer?.playState ?: PlayState.IDLE) == PlayState.IDLE

    private fun isInStartAbortState(): Boolean = kernelPlayer?.playState == PlayState.START_ABORT

    private val kernelEventListener = object : KernelPlayerBase.Listener {

        override fun onPrepared() {
            val player = kernelPlayer ?: return
            if (playbackPosition > 0 && !player.isStartPositionApplied()) {
                player.seekTo(playbackPosition)
            }
            dispatchPlayState(PlayState.PREPARED)
            if (autoStartOnPrepared) {
                autoStartOnPrepared = false
                startInPlaybackState()
            }
            if (!isMute()) {
                audioFocusHelper?.requestFocus()
            }
        }

        override fun onKernelPlayStateChanged() {
            reportPlayState()
        }

        override fun onInfo(what: Int, extra: Int) {
            when (what) {
                KernelPlayerBase.MEDIA_INFO_BUFFERING_START -> reportPlayState()

                KernelPlayerBase.MEDIA_INFO_BUFFERING_END -> reportPlayState()

                // 常亮由 reportPlayState() 统一驱动，不再在此单独置位
                KernelPlayerBase.MEDIA_INFO_RENDERING_START -> reportPlayState()

                KernelPlayerBase.MEDIA_INFO_VIDEO_ROTATION_CHANGED ->
                    activeRenderView?.setVideoRotation(extra)
            }
        }

        override fun onError() {
            reportPlayState()
            syncKeepScreenOn(PlayState.ERROR)
        }

        override fun onCompletion() {
            playbackPosition = 0
            progressSinkRef?.saveProgress(progressKey(), 0L)
            reportPlayState()
            syncKeepScreenOn(PlayState.COMPLETED)
        }

        override fun onVideoSizeChanged(width: Int, height: Int) {
            videoSizePx[0] = width
            videoSizePx[1] = height
            onVideoSizeReported(width, height)
            playController?.onVideoSizeChanged(width, height)
            activeRenderView?.let { render ->
                render.setScaleType(currentScaleType)
                render.setVideoSize(width, height)
            }
            // 视频尺寸到了内容矩形才会变（mpv 视图不随视频尺寸重排），补一次上报；
            // EXO 视图随后的 layout 回调会再报一次相同值，被 lastVideoRect 去重。
            notifyVideoRect()
        }
    }

    protected open fun onVideoSizeReported(width: Int, height: Int) = Unit

    @get:JvmName("getMediaPlayer")
    val mediaPlayer: KernelPlayer?
        get() = kernelPlayer

    open val duration: Long
        get() = if (isInPlaybackState()) kernelPlayer?.duration ?: 0L else 0L

    open val currentPosition: Long
        get() {
            if (isInPlaybackState()) {
                playbackPosition = kernelPlayer?.currentPosition ?: 0L
                return playbackPosition
            }
            return 0
        }

    open fun seekTo(pos: Long) {
        if (isInPlaybackState()) {
            kernelPlayer?.seekTo(pos)
        }
    }

    open fun selectTrack(track: TrackInfoBean) {
        kernelPlayer?.setTrack(track)
        reportPlayState()
    }

    open val isPlaying: Boolean
        get() = isInPlaybackState() && kernelPlayer?.isPlaying == true

    val bufferedPercentage: Int
        get() = kernelPlayer?.bufferedPercentage ?: 0

    open val tcpSpeed: Long
        get() = kernelPlayer?.tcpSpeed ?: 0L

    open fun setSpeed(speed: Float) {
        if (isInPlaybackState()) kernelPlayer?.setSpeed(speed)
    }

    open val speed: Float
        get() = if (isInPlaybackState()) kernelPlayer?.speed ?: 1f else 1f

    open fun isMute(): Boolean = false

    open fun setUrl(url: String) {
        setUrl(url, null)
    }

    open fun setUrl(url: String, headers: Map<String, String>?) {
        playUrl = url
        requestHeaders = headers
        contentGeneration++
        videoSizePx[0] = 0
        videoSizePx[1] = 0
        playController?.onVideoSizeCleared()
    }

    /** 当前已下发给播放器的地址，用于判断播放器是否已完成内容切换。 */
    val currentUrl: String?
        get() = playUrl

    val contentGen: Int
        get() = contentGeneration

    open fun forgetVideoSize() {
        videoSizePx[0] = 0
        videoSizePx[1] = 0
    }

    open fun setProgressKey(key: String?) {
        progressRecordKey = key
    }

    fun markZeroStartKeys(keys: List<String>) {
        if (ZeroStartGate.mark(zeroStartKeys, keys)) {
            AppLog.i("echo-zero-start mark n=" + keys.size + " pending=" + zeroStartKeys.size)
        }
    }

    open fun setProgressSink(sink: ProgressSink?) {
        progressSinkRef = sink
    }

    open fun skipPositionWhenPlay(position: Int) {
        playbackPosition = position.toLong()
    }

    open fun replay(resetPosition: Boolean) {
        val zeroStart = ZeroStartGate.consume(zeroStartKeys, progressKey())
        if (zeroStart) {
            AppLog.i("echo-zero-start apply key=" + progressKey())
        }
        if (resetPosition || zeroStart) {
            playbackPosition = 0
        }
        val player = kernelPlayer
        if (player == null) {
            AppLog.i("replay() called without kernel, fallback to start()")
            start()
            return
        }
        if (enableAudioFocus) {
            audioFocusHelper?.onNewPlayback()
        }
        // 复用内核换集/换线：replay 的语义就是「播」，prepared 后同样要补 start
        autoStartOnPrepared = true
        player.resetTrackSelection()
        if (player.keepRenderViewOnReset()) {
            player.reset()
            setOptions()
            player.setOptions()
            startPrepare(false)
        } else {
            startPrepare(true, true)
        }
    }

    open fun factoryRenderType(): Int =
        if (renderFactory is EngineTextureRenderViewFactory) 0 else 1

    open fun setRenderViewFactory(factory: PlayerRenderViewFactory) {
        // 记住配置声明的工厂，再由 [buildRenderFactory] 统一裁决（mpv 内核只能配 mpv 视图）
        requestedRenderFactory = factory
        renderFactory = buildRenderFactory()
    }

    open fun needsRenderRebuild(targetRenderType: Int): Boolean {
        val render = activeRenderView ?: return false
        return (targetRenderType == 1) != (render.getView() is SurfaceView)
    }

    open fun setScreenScaleType(screenScaleType: Int) {
        currentScaleType = screenScaleType
        activeRenderView?.setScaleType(screenScaleType)
        // 缩放模式改变会改内容矩形（mpv 视图不重排），补一次上报
        notifyVideoRect()
    }

    open val videoSize: IntArray
        get() = videoSizePx

    fun currentPlayerState(): Int = playerStateCode

    @Suppress("UNUSED_PARAMETER")
    open fun setMute(isMute: Boolean) = Unit

    private fun dispatchPlayState(playState: PlayState) {
        lastReportedPlayState = playState
        playController?.setPlayState(playState)
        syncKeepScreenOn(playState)
        if (!_playStateFlow.tryEmit(playState)) {
            AppLog.e("echo-player playState-flow-drop: " + playState)
        }
    }

    /**
     * 屏幕常亮的唯一真源：由播放状态驱动。
     *
     * 只要处于“加载中或播放中”（PREPARING 起），就保持常亮——避免首播/缓冲
     * 阶段等待 MEDIA_INFO_RENDERING_START 期间超过系统超时而熄屏。
     * 暂停、完成、出错、空闲时不常亮。
     */
    private fun syncKeepScreenOn(state: PlayState) {
        playerFrame.keepScreenOn = when (state) {
            PlayState.PREPARING, PlayState.PREPARED, PlayState.PLAYING,
            PlayState.BUFFERING, PlayState.BUFFERED -> true
            else -> false
        }
    }

    private fun reportPlayState() {
        val state = kernelPlayer?.playState ?: PlayState.IDLE
        if (state == lastReportedPlayState) return
        dispatchPlayState(state)
    }

    protected fun setPlayerState(playerState: Int) {
        playerStateCode = playerState
        playController?.setPlayerState(playerState)
    }

    interface VideoControllerHost {
        fun setPlayState(playState: PlayState)

        fun setPlayerState(playerState: Int)

        fun onVideoSizeChanged(width: Int, height: Int)

        fun onVideoSizeCleared()

        fun startProgress()

        /**
         * 控制器挂载到播放器容器上的 View。
         *
         * 默认返回控制器自身（直播等仍以 View 实现的控制器无需覆写）；
         * 纯 Compose 控制器本身不是 View，应覆写此方法返回其 ComposeView 宿主。
         */
        fun controllerView(): View? = this as? View

        fun onVideoRectChanged(left: Int, top: Int, width: Int, height: Int) = Unit
    }

    protected var playController: VideoControllerHost? = null

    open val videoController: VideoControllerHost?
        get() = playController

    open fun setVideoController(controller: VideoControllerHost?) {
        val old = playController
        old?.controllerView()?.let { playerFrame.removeView(it) }
        playController = controller
        lastVideoRect = null
        if (controller != null) {
            controller.controllerView()?.let { attach ->
                playerFrame.addView(
                    attach,
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT),
                )
            }
            val state = kernelPlayer?.playState ?: PlayState.IDLE
            controller.setPlayState(state)
            controller.setPlayerState(playerStateCode)
            if (state != PlayState.IDLE && state != PlayState.ERROR) {
                controller.startProgress()
            }
            notifyVideoRect()
        }
    }

    private var lastVideoRect: IntArray? = null

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        notifyVideoRect()
    }

    private fun notifyVideoRect() {
        val view = activeRenderView?.getView() ?: return
        // 优先取渲染视图申报的视频内容矩形（mpv 视图铺满容器，需按视频尺寸换算；
        // EXO 系视图自测量，contentRect 为 null 时退回视图矩形本身）。
        val content = activeRenderView?.contentRect()
        if (content != null) {
            notifyVideoRect(view.left + content.left, view.top + content.top, content.width(), content.height())
        } else {
            notifyVideoRect(view.left, view.top, view.width, view.height)
        }
    }

    private fun notifyVideoRect(left: Int, top: Int, width: Int, height: Int) {
        val controller = playController ?: return
        if (width <= 0 || height <= 0) return
        val rect = intArrayOf(left, top, width, height)
        if (rect.contentEquals(lastVideoRect)) return
        lastVideoRect = rect
        AppLog.i("echo-render-rect:" + left + "," + top + ":" + width + "x" + height)
        controller.onVideoRectChanged(left, top, width, height)
    }

    open fun releaseController(): VideoControllerHost? {
        val old = playController
        setVideoController(null)
        return old
    }

    open fun isFullScreen(): Boolean = false

    open fun togglePlay() {
        if (isPlaying) pause() else start()
    }

    open fun doScreenShot(): Bitmap? = activeRenderView?.doScreenShot()

    open fun attachContainerTo(host: ViewGroup?) {
        if (host == null) return
        val parent = playerFrame.parent as? ViewGroup
        if (parent === host) return
        kernelPlayer?.detachVideoSurface()
        parent?.removeView(playerFrame)
        val lp = playerFrame.layoutParams ?: LayoutParams(
            LayoutParams.MATCH_PARENT,
            LayoutParams.MATCH_PARENT,
        )
        host.addView(playerFrame, 0, lp)
        kernelPlayer?.onVideoWindowAttached()
    }

    open fun detachContainerFromHost() {
        val parent = playerFrame.parent as? ViewGroup
        if (parent == null || parent === this) return
        kernelPlayer?.detachVideoSurface()
        parent.removeView(playerFrame)
        addView(
            playerFrame,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT),
        )
    }

    open fun isContainerAttachedTo(host: ViewGroup?): Boolean =
        host != null && playerFrame.parent === host

    open fun playerContainer(): FrameLayout = playerFrame

    open fun bringControllerToFront() {
        playController?.controllerView()?.bringToFront()
    }

    fun hostActivity(): Activity? = PlayerUtils.scanForActivity(context)

    open val renderIsSurface: Boolean
        get() = activeRenderView?.getView() is SurfaceView

    protected fun renderView(): PlayerRenderView? = activeRenderView

    protected fun renderViewFactory(): PlayerRenderViewFactory = renderFactory

    override fun onSaveInstanceState(): Parcelable? {
        saveProgress()
        return super.onSaveInstanceState()
    }

    companion object {

        // 真实定义在 ScreenScale（player.host）：mpv 渲染视图也要用，避免 mpv 包反向依赖本类
        const val SCREEN_SCALE_DEFAULT = ScreenScale.DEFAULT
        const val SCREEN_SCALE_16_9 = ScreenScale.RATIO_16_9
        const val SCREEN_SCALE_4_3 = ScreenScale.RATIO_4_3
        const val SCREEN_SCALE_MATCH_PARENT = ScreenScale.MATCH_PARENT
        const val SCREEN_SCALE_ORIGINAL = ScreenScale.ORIGINAL
        const val SCREEN_SCALE_CENTER_CROP = ScreenScale.CENTER_CROP

        const val PLAYER_NORMAL = ScreenMode.PLAYER_NORMAL
        const val PLAYER_FULL_SCREEN = ScreenMode.PLAYER_FULL_SCREEN
        const val PLAYER_TINY_SCREEN = ScreenMode.PLAYER_TINY_SCREEN

        private const val PLAY_STATE_FLOW_BUFFER = 8
    }
}
