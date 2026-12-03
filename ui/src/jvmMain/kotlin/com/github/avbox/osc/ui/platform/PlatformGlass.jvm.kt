package com.github.avbox.osc.ui.platform

import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 桌面端的玻璃近似。
 *
 * 上游 Windows 版同样没有 `RenderEffect` 采样，用的是"半透明面 + 阴影"的观感，
 * 所以这里的 actual 不做背景模糊：面板 = 底色（调用方给的 containerColor）+ 圆角裁剪 + 投影。
 * 以后若要更接近 Android，可在这里接 Skia 的 `ImageFilter.makeBlur` 采样下层图层。
 */

private object DesktopGlassBackdrop : GlassBackdrop

actual fun isPlatformGlassSupported(): Boolean = true

@Composable
actual fun rememberPlatformLayerBackdrop(onDraw: (ContentDrawScope.() -> Unit)?): GlassBackdrop =
    remember { DesktopGlassBackdrop }

actual fun emptyGlassBackdrop(): GlassBackdrop = DesktopGlassBackdrop

@Composable
actual fun rememberPlatformCombinedBackdrop(
    first: GlassBackdrop,
    second: GlassBackdrop,
): GlassBackdrop = remember(first, second) { first }

actual fun Modifier.platformLayerBackdrop(
    backdrop: GlassBackdrop,
    recordBounds: ((Size) -> Rect?)?,
    pauseRecording: () -> Boolean,
): Modifier = this

actual fun Modifier.platformDrawBackdrop(
    backdrop: GlassBackdrop,
    shape: () -> Shape,
    effects: GlassEffectScope.() -> Unit,
    fallbackColor: Color,
    highlight: (() -> GlassHighlight?)?,
    shadow: (() -> GlassShadow?)?,
    innerShadow: (() -> GlassInnerShadow?)?,
    layerBlock: (GraphicsLayerScope.() -> Unit)?,
    onDrawSurface: (DrawScope.() -> Unit)?,
): Modifier {
    val resolvedShape = shape()
    val shadowSpec = shadow?.invoke()
    var modifier = this
    if (shadowSpec != null && shadowSpec.alpha > 0.01f) {
        modifier = modifier.shadow(
            elevation = shadowSpec.radius * shadowSpec.alpha,
            shape = resolvedShape,
            clip = false,
            ambientColor = shadowSpec.color,
            spotColor = shadowSpec.color,
        )
    }
    return modifier
        .clip(resolvedShape)
        .background(fallbackColor)
        .drawWithContent {
            drawContent()
            // onDrawSurface 只用于叠一层半透明着色；颜色由调用方在 lambda 里给出
            onDrawSurface?.invoke(this)
        }
}

// 桌面端不需要着色器：径向渐变就能画出同样的亮斑
actual fun isPressHighlightShaderSupported(): Boolean = true

actual fun capsuleShape(): Shape = CircleShape

actual fun continuousRoundedShape(
    topStart: Dp,
    topEnd: Dp,
    bottomEnd: Dp,
    bottomStart: Dp,
): Shape = RoundedCornerShape(
    topStart = CornerSize(topStart),
    topEnd = CornerSize(topEnd),
    bottomEnd = CornerSize(bottomEnd),
    bottomStart = CornerSize(bottomStart),
)

/** 桌面端用径向渐变替代 Android 的 RuntimeShader（观感一致，无需着色器编译） */
actual fun Modifier.pressHighlight(
    progress: () -> Float,
    position: (Size) -> Offset,
): Modifier = this.drawWithContent {
    val p = progress()
    if (p > 0f) {
        val current = position(size)
        val radius = size.minDimension * 1.2f
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(
                    Color.White.copy(0.12f * p),
                    Color.Transparent,
                ),
                center = current,
                radius = radius,
            ),
        )
    }
    drawContent()
}
