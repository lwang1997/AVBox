package com.github.avbox.osc.player.controller

import androidx.annotation.StringRes
import com.github.avbox.osc.R
import com.github.avbox.osc.player.effect.anime4k.Anime4kMode
import com.github.avbox.osc.player.effect.anime4k.Anime4kTier

/**
 * Anime4K 枚举的 Android 资源映射。
 *
 * 枚举本身已下沉到 `:ui`，标签用 Compose Resources（`label: StringResource`）——
 * 那是给 Compose 用的。控制器 / OSD 这类非 Composable 代码只有 `Context`，
 * 拿不到 `StringResource`，所以在 Android 侧补一份 `@StringRes Int` 映射，
 * 走 `context.getString(...)`。两份映射的键必须一致。
 */
@StringRes
fun Anime4kTier.labelRes(): Int = when (this) {
    Anime4kTier.Light -> R.string.player_anime4k_tier_light
    Anime4kTier.Standard -> R.string.player_anime4k_tier_standard
    Anime4kTier.High -> R.string.player_anime4k_tier_high
    Anime4kTier.Ultra -> R.string.player_anime4k_tier_ultra
    Anime4kTier.UpscaleOnly -> R.string.player_anime4k_tier_upscale
}

@StringRes
fun Anime4kMode.labelRes(): Int = when (this) {
    Anime4kMode.Anime -> R.string.player_anime4k_mode_anime
    Anime4kMode.RealMovie -> R.string.player_anime4k_mode_real_movie
}
