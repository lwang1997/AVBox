package com.github.avbox.osc.player.host

/**
 * 画面缩放模式。
 *
 * 值就是历史上下发给渲染层的 int（上游 `BasePlayerView.SCREEN_SCALE_*` 的序列），
 * 不能重排：`play_render` / `play_scale` 已把数字存进 KV。
 *
 * 放在 `player.host` 是因为它属于「渲染视图接缝」的公共词汇：
 * - `player` 层的 `BasePlayerView` 与 `controller` 的文案映射读这里；
 * - `player.mpv` 的渲染视图读这里。
 * 若留在 `player.BasePlayerView`，mpv 包就得 import `osc.player`，
 * 会与 `player → thirdparty → mpv` 一并成环（门禁 `pkg_cycles` 拦）。
 */
object ScreenScale {

    const val DEFAULT = 0

    const val RATIO_16_9 = 1

    const val RATIO_4_3 = 2

    const val MATCH_PARENT = 3

    const val ORIGINAL = 4

    const val CENTER_CROP = 5
}
