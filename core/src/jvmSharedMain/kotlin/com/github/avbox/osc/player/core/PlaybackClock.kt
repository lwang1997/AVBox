package com.github.avbox.osc.player.core

/**
 * 播放器时间轴的最小抽象 —— 字幕引擎只需要"是否在播 + 当前进度"。
 *
 * 桌面端的 libmpv 实现与 Android 的 ExoPlayer 实现都实现本接口，
 * 因此 `:source` 的字幕引擎不必依赖任何平台播放器类型。
 */
interface PlaybackClock {
    val isPlaying: Boolean
    val currentPosition: Long
}
