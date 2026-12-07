package com.github.avbox.osc.player

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.Surface
import android.view.SurfaceHolder
import androidx.media3.common.Effect
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import com.github.avbox.osc.player.core.DecodeKindRule
import androidx.media3.common.Player
import androidx.media3.common.text.Cue
import com.github.avbox.osc.player.core.CodecPreferences
import com.github.avbox.osc.player.core.KernelMediaInfo
import com.github.avbox.osc.player.core.KernelPlayer
import com.github.avbox.osc.player.core.PlayState
import com.github.avbox.osc.player.core.PlaybackStateMachine
import com.github.avbox.osc.player.core.PlayerDecodeKind
import com.github.avbox.osc.player.core.TrackInfo
import com.github.avbox.osc.player.core.TrackInfoBean
import com.github.avbox.osc.player.core.VideoCodecObserver
import com.github.avbox.osc.player.core.deriveKernelPlayState
import com.github.avbox.osc.player.engine.AudioCodecChoice
import com.github.avbox.osc.player.engine.PlayerEngine
import com.github.avbox.osc.player.engine.PlayerEngineConfig
import com.github.avbox.osc.player.effect.PictureEffectHost
import com.github.avbox.osc.player.effect.PictureEffects
import com.github.avbox.osc.util.KVKeys
import com.github.avbox.osc.util.KV
import com.github.avbox.osc.util.AppLog
import kotlinx.coroutines.flow.StateFlow

class ExoPlayer(context: Context) : KernelPlayer(), PictureEffectHost {

    private val appContext: Context = context.applicationContext

    private var engine: PlayerEngine? = null

    val stateMachine = PlaybackStateMachine()

    private val mainHandler = Handler(Looper.getMainLooper())

    override val playState: PlayState
        get() = stateMachine.currentState

    override val stateFlow: StateFlow<PlayState>
        get() = stateMachine.state

    private var onCuesListener: KernelPlayer.CuesListener? = null

    private var useDiskCacheFlag = false

    private var contentKeyValue = ""

    private var awaitingPrepared = false

    private var pendingSpeed: Float? = null

    override fun initPlayer() {
        val config = PlayerEngineConfig(
            bufferTimes = bufferTimes(),
            tunnelingRequested = KV.get(KVKeys.PLAY_TUNNEL, false),
            surfaceRender = KV.get(KVKeys.PLAY_RENDER, 1) == 1,
            preferAac = KV.get(KVKeys.PLAY_PREFER_AAC, false),
            dynamicScheduling = KV.get(
                KVKeys.EXO_VIDEO_DYNAMIC_SCHEDULING,
                KVKeys.EXO_VIDEO_DYNAMIC_SCHEDULING_DEFAULT,
            ),
            playbackLooper = if (PreloadManagerHolder.enabled()) PreloadManagerHolder.preloadLooper() else null,
            preloadTargetChecker = { url, headers -> PreloadManagerHolder.isPreloadTargetUrl(url, headers) },
            playCacheEnabled = { KV.get(KVKeys.PLAY_CACHE, false) },
            videoCodecObserver = codecObserver,
        )
        val newEngine = PlayerEngine(appContext, config)
        engine = newEngine
        newEngine.useDiskCache = useDiskCacheFlag
        newEngine.setContentKey(contentKeyValue)
        pendingSpeed?.let { newEngine.setSpeed(it) }
        newEngine.videoSizeListener = PlayerEngine.VideoSizeListener { width, height, rotation ->
            playerEventListener?.onVideoSizeChanged(width, height)
            if (rotation > 0) {
                playerEventListener?.onInfo(MEDIA_INFO_VIDEO_ROTATION_CHANGED, rotation)
            }
        }
        newEngine.playbackStateListener = { state -> dispatchPlaybackState(state) }
        newEngine.kernelSignalListener = { dispatchKernelSignal() }
        newEngine.retryAsHlsListener = { awaitingPrepared = true }
        newEngine.addErrorListener { _, _ ->
            stateMachine.onError()
            playerEventListener?.onError()
        }
        newEngine.setOnCuesListener { cues -> onCuesListener?.onCues(cues) }
        AppLog.i("echo-m7b-engine-bridge-ready")
    }

    override fun setDataSource(path: String, headers: Map<String, String>?) {
        stateMachine.onContentReplaced()
        PictureEffects.onContentReplaced(path)
        engine?.setDataSource(path, headers, KV.get(KVKeys.PLAYER_IS_LIVE, false))
    }

    override fun prepareAsync() {
        val current = engine ?: return
        PictureEffects.onPrepare(this, current.isTunnelingEnabled)
        current.setStartPosition(startPosition)
        if (!current.prepare()) return
        awaitingPrepared = true
        stateMachine.onPrepareRequested()
        markStartPositionApplied()
    }

    override fun start(): Boolean {
        val current = engine ?: return false
        if (!stateMachine.currentState.isInPlaybackState) return false
        current.start()
        stateMachine.onPlayRequested()
        return true
    }

    override fun pause(): Boolean {
        val current = engine ?: return false
        if (!stateMachine.currentState.isInPlaybackState) return false
        if (!current.isPlaying) return false
        current.pause()
        stateMachine.onPauseRequested()
        return true
    }

    override fun stop(): Boolean {
        val current = engine ?: return false
        if (stateMachine.currentState == PlayState.PAUSED) return false
        current.stop()
        stateMachine.onStopRequested()
        return true
    }

    override fun abortStart() {
        stateMachine.onStartAborted()
    }

    fun stopForFrameClear() {
        engine?.stop()
    }

    override fun reset() {
        awaitingPrepared = false
        engine?.reset()
        stateMachine.onReset()
    }

    override fun release() {
        PictureEffects.onPlayerReleased(this)
        engine?.release()
        engine = null
        awaitingPrepared = false
        stateMachine.onReset()
    }

    override fun keepRenderViewOnReset(): Boolean = true

    override fun resetTrackSelection() {
        engine?.resetTrackSelection()
    }

    override fun seekTo(time: Long) {
        if (stateMachine.currentState == PlayState.PAUSED) {
            stateMachine.onSeekWhilePaused()
        }
        engine?.seekTo(time)
    }

    override val isPlaying: Boolean get() = engine?.isPlaying ?: false

    override val currentPosition: Long get() = engine?.currentPosition ?: 0L

    override val duration: Long get() = engine?.duration ?: 0L

    override val bufferedPercentage: Int get() = engine?.bufferedPercentage ?: 0

    override val tcpSpeed: Long get() = engine?.tcpSpeed ?: 0L

    override val speed: Float get() = engine?.speed ?: pendingSpeed ?: 1f

    override fun setSpeed(speed: Float) {
        pendingSpeed = speed
        engine?.setSpeed(speed)
    }

    override fun setSurface(surface: Surface?) {
        engine?.setVideoSurface(surface)
    }

    override fun setDisplay(holder: SurfaceHolder?) {
        engine?.setDisplay(holder)
    }

    override fun clearDisplay() {
        engine?.clearVideoOutput()
    }

    override fun detachVideoSurface() {
        engine?.detachVideoSurface()
    }

    override fun setVolume(leftVolume: Float, rightVolume: Float) {
        engine?.setVolume(leftVolume, rightVolume)
    }

    override fun setLooping(isLooping: Boolean) {
        engine?.setLooping(isLooping)
    }

    override fun setOptions() {
        engine?.setOptions()
    }

    private fun dispatchPlaybackState(state: Int) {
        if (awaitingPrepared) {
            if (state == Player.STATE_READY) {
                awaitingPrepared = false
                stateMachine.onPrepared()
                stateMachine.onRenderingStart()
                val listener = playerEventListener ?: return
                listener.onPrepared()
                listener.onInfo(MEDIA_INFO_RENDERING_START, 0)
            }
            return
        }
        when (state) {
            Player.STATE_BUFFERING -> {
                stateMachine.onBufferingStart()
                playerEventListener?.onInfo(MEDIA_INFO_BUFFERING_START, engine?.bufferedPercentage ?: 0)
            }

            Player.STATE_READY -> {
                stateMachine.onBufferingEnd(engine?.kernelIsPlaying == true)
                playerEventListener?.onInfo(MEDIA_INFO_BUFFERING_END, engine?.bufferedPercentage ?: 0)
            }

            Player.STATE_ENDED -> {
                stateMachine.onCompletion()
                playerEventListener?.onCompletion()
            }
        }
    }

    private fun dispatchKernelSignal() {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            alignKernelPlayState()
        } else {
            mainHandler.post { alignKernelPlayState() }
        }
    }

    private fun alignKernelPlayState() {
        if (awaitingPrepared) return
        when (stateMachine.currentState) {
            PlayState.IDLE, PlayState.START_ABORT, PlayState.ERROR -> return
            else -> Unit
        }
        val current = engine ?: return
        val next = deriveKernelPlayState(
            current.kernelPlayback,
            current.kernelPlayWhenReady,
            current.kernelIsPlaying,
            current.kernelSuppressed,
        ) ?: return
        if (stateMachine.alignWithKernel(next)) {
            playerEventListener?.onKernelPlayStateChanged()
        }
    }

    override fun setContentKey(key: String?) {
        contentKeyValue = key ?: ""
        engine?.setContentKey(contentKeyValue)
    }

    override fun setUseDiskCache(enabled: Boolean) {
        useDiskCacheFlag = enabled
        engine?.useDiskCache = enabled
    }

    override fun notifyVideoOutputResolution(width: Int, height: Int) {
        engine?.notifyVideoOutputResolution(width, height)
    }

    override fun setEffectCanvasSize(width: Int, height: Int) {
        engine?.setEffectCanvasSize(width, height)
    }

    override fun redrawVideoFrame() {
        engine?.redrawVideoFrame()
    }

    override fun applyVideoEffects(effects: List<Effect>) {
        engine?.applyVideoEffects(effects)
    }

    override fun isPictureEffectsActive(): Boolean = engine?.isPictureEffectsActive ?: false

    override fun isPictureHdrSource(): Boolean = engine?.isPictureHdrSource ?: false

    override val isTunnelingEnabled: Boolean
        get() = engine?.isTunnelingEnabled ?: false

    override fun getTrackInfo(): TrackInfo = engine?.getTrackInfo() ?: TrackInfo()

    override fun setTrack(track: TrackInfoBean?) {
        engine?.setTrack(track)
    }

    override fun selectTrack(track: TrackInfoBean?) {
        engine?.selectTrack(track)
    }

    override fun restoreTracks() {
        engine?.restoreTracks()
    }

    override fun loadDefaultSubtitleTrack() {
        engine?.loadDefaultSubtitleTrack()
    }

    override fun ensureSubtitleTrackSelected() {
        engine?.ensureSubtitleTrackSelected()
    }

    override fun setOnCuesListener(listener: KernelPlayer.CuesListener?) {
        onCuesListener = listener
        engine?.setOnCuesListener(listener?.let { target -> { cues -> target.onCues(cues) } })
    }

    override fun setInternalSubtitleDelay(milliseconds: Int) {
        engine?.setInternalSubtitleDelay(milliseconds)
    }

    override fun droppedFrames(): Long = engine?.droppedFrames ?: 0L

    override fun rebufferCount(): Int = engine?.rebufferCount ?: 0

    override fun videoDecoderName(): String = engine?.videoDecoderName ?: ""

    override fun videoDecodeKind(): PlayerDecodeKind = engine?.videoDecodeKind ?: PlayerDecodeKind.UNKNOWN

    fun audioCodecChoice(): AudioCodecChoice? = engine?.audioCodecChoice

    override fun audioRendererName(): String? = engine?.audioRendererName

    override fun selectedVideoMimeType(): String? = engine?.getSelectedVideoFormat()?.sampleMimeType

    /**
     * 把 Media3 的 `Format` 折算成中性快照。
     *
     * 信息面板只认 [KernelMediaInfo]，不再直接摸 `Format`，因此换成 libmpv 内核时
     * 同一套面板代码仍然可用（拿不到的字段按 0/空串降级）。
     */
    override fun mediaInfo(): KernelMediaInfo {
        val video = engine?.getSelectedVideoFormat()
        val audio = engine?.getSelectedAudioFormat()
        val choice = engine?.audioCodecChoice
        val videoMime = video?.sampleMimeType
        val audioMime = audio?.sampleMimeType
        return KernelMediaInfo(
            videoCodec = codecLabel(videoMime),
            width = video?.width ?: 0,
            height = video?.height ?: 0,
            frameRate = video?.frameRate ?: 0f,
            videoBitrate = video?.bitrate?.toLong() ?: 0L,
            videoMimeType = videoMime,
            videoCodecs = video?.codecs,
            decoderName = videoDecoderName(),
            decodeKind = videoDecodeKind(),
            hdr = isPictureHdrSource(),
            audioCodec = codecLabel(audioMime),
            audioMimeType = audioMime,
            audioCodecs = audio?.codecs,
            audioDecoderName = choice?.name ?: "",
            audioDecodeKind = choice?.let {
                DecodeKindRule.kindOf(it.name, it.hardwareAccelerated, it.softwareOnly)
            } ?: PlayerDecodeKind.UNKNOWN,
            audioChannels = audio?.channelCount ?: 0,
            sampleRate = audio?.sampleRate ?: 0,
            audioBitrate = audio?.bitrate?.toLong() ?: 0L,
            audioRenderer = audioRendererName(),
            tunneling = isTunnelingEnabled,
            droppedFrames = droppedFrames(),
            rebufferCount = rebufferCount(),
            measuredFrameRate = measuredFrameRate(),
            hasVideo = video != null,
            hasAudio = audio != null,
            cueRenderSupported = cueRenderSupported,
            kernelName = com.github.avbox.osc.util.LanguageManager
                .localized(appContext).getString(com.github.avbox.osc.R.string.player_exo),
        )
    }

    /** 采样 MIME 短名。面板要显示「H.264」这类人类可读名，而不是 `video/avc`。 */
    private fun codecLabel(mime: String?): String = when (mime) {
        MimeTypes.VIDEO_H264 -> "H.264"
        MimeTypes.VIDEO_H265 -> "H.265"
        MimeTypes.VIDEO_AV1 -> "AV1"
        MimeTypes.VIDEO_VP9 -> "VP9"
        MimeTypes.VIDEO_MP4V -> "MPEG-4"
        MimeTypes.AUDIO_AAC -> "AAC"
        MimeTypes.AUDIO_AC3 -> "AC-3"
        MimeTypes.AUDIO_E_AC3 -> "E-AC-3"
        MimeTypes.AUDIO_DTS, MimeTypes.AUDIO_DTS_HD -> "DTS"
        MimeTypes.AUDIO_OPUS -> "Opus"
        MimeTypes.AUDIO_FLAC -> "FLAC"
        MimeTypes.AUDIO_MPEG -> "MP3"
        MimeTypes.AUDIO_TRUEHD -> "TrueHD"
        else -> mime?.substringAfter('/')?.uppercase(java.util.Locale.US) ?: ""
    }

    override fun measuredFrameRate(): Float = engine?.measuredFrameRate ?: 0f

    override fun sampleFrameRate() {
        engine?.sampleFrameRate()
    }

    override fun setFrameRateTracking(enabled: Boolean) {
        engine?.setFrameRateTracking(enabled)
    }

    val selectedVideoFormat: Format?
        get() = engine?.getSelectedVideoFormat()

    val selectedAudioFormat: Format?
        get() = engine?.getSelectedAudioFormat()

    override fun lastErrorKind(): Int = engine?.lastErrorKind ?: ERROR_KIND_UNKNOWN

    override fun lastErrorTrackKind(): Int = engine?.lastErrorTrackKind ?: ERROR_TRACK_UNKNOWN

    override fun lastErrorFormatId(): String? = engine?.lastErrorFormatId

    override fun lastErrorCodeName(): String? = engine?.lastErrorCodeName

    override fun lastErrorHttpStatus(): Int = engine?.lastErrorHttpStatus ?: 0

    override fun lastErrorExceedsDecodeCapability(): Boolean = engine?.lastErrorExceedsDecodeCapability ?: false

    override fun lastErrorTenBitFormat(): Boolean = engine?.lastErrorTenBitFormat ?: false

    private fun bufferTimes(): Int {
        val value = KV.get(KVKeys.BUFFER_TIMES, KVKeys.BUFFER_TIMES_DEFAULT)
        return value.coerceIn(1, 10)
    }

    companion object {

        const val ERROR_KIND_UNKNOWN = 0
        const val ERROR_KIND_NETWORK = 1
        const val ERROR_KIND_DECODE = 2

        const val ERROR_TRACK_UNKNOWN = 0
        const val ERROR_TRACK_AUDIO = 1
        const val ERROR_TRACK_VIDEO = 2

        @JvmStatic
        fun setPreferSoftwareDecode(prefer: Boolean) {
            CodecPreferences.preferSoftwareDecode = prefer
        }

        @JvmStatic
        fun isPreferSoftwareDecode(): Boolean = CodecPreferences.preferSoftwareDecode
    }
}
