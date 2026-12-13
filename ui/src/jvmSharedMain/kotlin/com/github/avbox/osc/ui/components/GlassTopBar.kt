package com.github.avbox.osc.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.ui.navbar.InteractiveHighlight
import com.github.avbox.osc.ui.theme.LiquidGlassState
import kotlin.math.min
import com.github.avbox.osc.ui.platform.GlassBackdrop
import com.github.avbox.osc.ui.platform.PlatformGraphics
import com.github.avbox.osc.ui.platform.isPlatformGlassSupported
import com.github.avbox.osc.ui.platform.platformDrawBackdrop
import com.github.avbox.osc.ui.platform.emptyGlassBackdrop
import com.github.avbox.osc.ui.platform.GlassHighlight
import com.github.avbox.osc.ui.platform.GlassShadow

val LocalTopBarGlassBackdrop = compositionLocalOf<GlassBackdrop?> { null }

val LocalTopBarGlassPauseRecording = compositionLocalOf { { false } }

@Composable
fun Modifier.glassTopBarSurface(
    shape: Shape,
    fallbackColor: Color,
    pressEffect: Boolean = true,
): Modifier = glassSurface(LocalTopBarGlassBackdrop.current, shape, fallbackColor, pressEffect)

@Composable
fun Modifier.glassSurface(
    shape: Shape,
    fallbackColor: Color,
    pressEffect: Boolean = true,
): Modifier = glassSurface(emptyGlassBackdrop(), shape, fallbackColor, pressEffect)

/**
 * 采样 [backdrop] 的玻璃表面（顶栏按钮 / 悬浮按钮共用）。
 *
 * @param lensCap 折射上限：顶栏那种横向胶囊用整块面板的一半即可，但 48dp 的圆钮
 *   套同一个上限会被扭曲成鱼眼，所以按控件尺寸单独收一档。
 * @param shadowRadius 投影扩散半径：悬浮在内容之上的按钮比顶栏按钮要多一点层次。
 */
@Composable
fun Modifier.glassSurface(
    backdrop: GlassBackdrop?,
    shape: Shape,
    fallbackColor: Color,
    pressEffect: Boolean = true,
    lensCap: Dp? = null,
    shadowRadius: Dp = 8.dp,
): Modifier {
    val config = LiquidGlassState.config
    val glassEnabled = backdrop != null &&
        config.controlsEnabled &&
        isPlatformGlassSupported()
    if (!glassEnabled) {
        return this.clip(shape).background(fallbackColor)
    }

    val density = LocalDensity.current
    val blurPx = with(density) { config.blurDp.dp.toPx() }
    val distortionPx = with(density) { config.distortionDp.dp.toPx() }
    val supportsLens = PlatformGraphics.isLensSupported()
    val isLightTheme = !isSystemInDarkTheme()
    val containerColor = MaterialTheme.colorScheme.surfaceContainer.copy(
        alpha = 0.4f * config.containerAlphaScale
    )
    val animationScope = rememberCoroutineScope()
    val interactiveHighlight =
        if (pressEffect) remember(animationScope) { InteractiveHighlight(animationScope) } else null

    return this.platformDrawBackdrop(
        backdrop = backdrop,
        shape = { shape },
        effects = {
            colorControls(
                brightness = config.contentBrightness,
                contrast = config.contentContrast,
                saturation = config.contentSaturation,
            )
            blur(blurPx)
            if (supportsLens) {
                val naturalCap = size.minDimension / 2f
                val cap = lensCap?.toPx()?.coerceAtMost(naturalCap) ?: naturalCap
                val refraction = min(distortionPx, cap)
                lens(
                    refraction,
                    refraction,
                    chromaticAberration = config.dispersion,
                )
            }
        },
        highlight = { GlassHighlight.Default },
        shadow = {
            GlassShadow(
                radius = shadowRadius,
                color = Color.Black.copy(if (isLightTheme) 0.1f else 0.2f),
            )
        },
        layerBlock = interactiveHighlight?.let(::pressGrowthLayerBlock),
        onDrawSurface = { drawRect(containerColor) },
    )
        .then(interactiveHighlight?.modifier ?: Modifier)
        .then(interactiveHighlight?.gestureModifier ?: Modifier)
}

private fun pressGrowthLayerBlock(
    interactiveHighlight: InteractiveHighlight,
): GraphicsLayerScope.() -> Unit = {
    val progress = interactiveHighlight.pressProgress
    if (progress > 0f && size.height > 0f && size.width > 0f) {
        val growthPx = 4.dp.toPx() * progress
        scaleY = 1f + growthPx / size.height
        scaleX = 1f + growthPx / size.maxDimension
    }
}
