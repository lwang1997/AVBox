package com.github.avbox.osc.player.core

import androidx.media3.common.Effect

/**
 * 画面效果宿主：谁可以「被挂上滤镜」。
 *
 * 放在 `player.core` 而不是 `player.effect`，是因为 [KernelPlayer] 直接继承它：
 * 接口属于内核契约层，具体实现（Anime4K、亮度/噪点等）才在 `player.effect`。
 * 反过来放会让 `core → effect → core` 成环（门禁 `pkg_cycles` 会拦）。
 */
interface PictureEffectHost {

    val isPlaying: Boolean

    fun isPictureEffectsActive(): Boolean

    fun isPictureHdrSource(): Boolean

    fun redrawVideoFrame()

    fun applyVideoEffects(effects: List<Effect>)
}
