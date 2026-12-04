package com.github.avbox.osc.player.core

import kotlinx.coroutines.flow.StateFlow

/**
 * 播放内核的平台无关骨架。
 *
 * 起播位置、事件监听、播放状态与轨道查询对所有内核（Android 的 Media3 / 桌面的 libmpv）
 * 都一样；只有「把画面挂到哪个渲染表面」是平台相关的，留给子类实现。
 *
 * Android 侧 `KernelPlayer` 继承本类并补 `setSurface`/`setDisplay`；
 * 桌面 libmpv 实现直接继承本类，用 `--wid` 嵌窗口即可。
 */
abstract class KernelPlayerBase : PlaybackClock {

    interface Listener {
        fun onError()
        fun onCompletion()
        fun onInfo(what: Int, extra: Int)
        fun onPrepared()
        fun onVideoSizeChanged(width: Int, height: Int)
        fun onKernelPlayStateChanged() {}
    }

    @JvmField
    var playerEventListener: Listener? = null

    @Volatile
    private var initialPosition: Long = 0

    @Volatile
    private var startPositionApplied: Boolean = false

    abstract fun initPlayer()

    abstract fun setDataSource(path: String, headers: Map<String, String>?)

    abstract fun start(): Boolean

    abstract fun pause(): Boolean

    abstract fun stop(): Boolean

    open fun abortStart() {}

    abstract fun prepareAsync()

    fun setStartPosition(position: Long) {
        initialPosition = maxOf(0L, position)
        startPositionApplied = false
    }

    protected val startPosition: Long
        get() = initialPosition

    protected fun markStartPositionApplied() {
        startPositionApplied = true
    }

    fun isStartPositionApplied(): Boolean = startPositionApplied

    abstract fun reset()

    open fun keepRenderViewOnReset(): Boolean = false

    open fun resetTrackSelection() {}

    open fun getTrackInfo(): TrackInfo = TrackInfo()

    open fun setTrack(track: TrackInfoBean?) {}

    abstract val playState: PlayState

    abstract val stateFlow: StateFlow<PlayState>

    abstract fun seekTo(time: Long)

    abstract fun release()

    abstract val duration: Long

    abstract val bufferedPercentage: Int

    abstract fun setVolume(leftVolume: Float, rightVolume: Float)

    abstract fun setLooping(isLooping: Boolean)

    abstract fun setOptions()

    abstract fun setSpeed(speed: Float)

    abstract val speed: Float

    abstract val tcpSpeed: Long

    companion object {

        const val MEDIA_INFO_RENDERING_START = 3

        const val MEDIA_INFO_BUFFERING_START = 701

        const val MEDIA_INFO_BUFFERING_END = 702

        const val MEDIA_INFO_VIDEO_ROTATION_CHANGED = 10001
    }
}
