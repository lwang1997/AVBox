package com.github.avbox.osc.ui.platform

import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.Backdrop
import com.kyant.backdrop.BackdropEffectScope
import com.kyant.backdrop.RuntimeShader
import com.kyant.backdrop.asComposeShader
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.emptyBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberCombinedBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.colorControls
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.isRenderEffectSupported
import com.kyant.backdrop.isRuntimeShaderSupported
import com.kyant.backdrop.shadow.InnerShadow
import com.kyant.backdrop.shadow.Shadow
import com.kyant.capsule.ContinuousCapsule
import com.kyant.capsule.ContinuousRoundedRectangle

actual fun isPlatformGlassSupported(): Boolean = isRenderEffectSupported()

/** 手机端触摸滚动会正常派发 nestedScroll，保持「滚到顶栏下方才淡入」。 */
actual fun platformTopBarChromeAlwaysOn(): Boolean = false

/** 手机端内容避让导航条（与既有排版一致）。 */
actual fun platformGlassContentOverlapsNavbar(): Boolean = false

/** 手机端保持既有字号（labelSmall 已是设计值）。 */
actual fun platformNavLabelScale(): Float = 1f

/** 手机端图标沿用设计稿 24dp。 */
actual fun platformNavIconDp(): Int = 24

/**
 * @param backdrop 采样源（单个录制层，或合并后的合成层）
 * @param layer 只有单层录制才有；`platformLayerBackdrop` 用它做录制挂载
 */
internal class AndroidGlassBackdrop(
    val backdrop: Backdrop,
    val layer: LayerBackdrop? = null,
) : GlassBackdrop

private fun GlassBackdrop.sourceOrNull(): Backdrop? = (this as? AndroidGlassBackdrop)?.backdrop

private fun GlassBackdrop.layerOrNull(): LayerBackdrop? = (this as? AndroidGlassBackdrop)?.layer

@Composable
actual fun rememberPlatformLayerBackdrop(onDraw: (ContentDrawScope.() -> Unit)?): GlassBackdrop {
    val layer = if (onDraw != null) {
        rememberLayerBackdrop(onDraw = onDraw)
    } else {
        rememberLayerBackdrop()
    }
    return AndroidGlassBackdrop(layer, layer)
}

actual fun emptyGlassBackdrop(): GlassBackdrop = AndroidGlassBackdrop(emptyBackdrop())

@Composable
actual fun rememberPlatformCombinedBackdrop(
    first: GlassBackdrop,
    second: GlassBackdrop,
): GlassBackdrop {
    val a = first.sourceOrNull()
    val b = second.sourceOrNull()
    // 两端都是采样源才能合并；否则退回第一层，避免调用方拿到空
    if (a == null || b == null) return if (a != null) first else second
    return AndroidGlassBackdrop(rememberCombinedBackdrop(a, b))
}

actual fun Modifier.platformLayerBackdrop(
    backdrop: GlassBackdrop,
    recordBounds: ((Size) -> Rect?)?,
    pauseRecording: () -> Boolean,
): Modifier {
    val layer = backdrop.layerOrNull() ?: return this
    return this.layerBackdrop(layer, recordBounds, pauseRecording)
}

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
    surfaceBehindContent: Boolean,
): Modifier {
    val source = backdrop.sourceOrNull() ?: return this.clip(shape()).background(fallbackColor)
    if (!isPlatformGlassSupported()) return this.clip(shape()).background(fallbackColor)

    return this.drawBackdrop(
        backdrop = source,
        shape = shape,
        effects = { AndroidGlassEffectScope(this).effects() },
        // 保持"在绘制时读状态"的语义：lambda 里再求值，动画值不会退化成重组驱动
        highlight = highlight?.let { source ->
            {
                source()?.let { spec -> Highlight.Default.copy(width = spec.width, alpha = spec.alpha) }
            }
        },
        shadow = shadow?.let { source ->
            {
                source()?.let { spec ->
                    Shadow(
                        radius = spec.radius,
                        offset = spec.offset,
                        color = spec.color,
                        alpha = spec.alpha,
                    )
                }
            }
        },
        innerShadow = innerShadow?.let { source ->
            {
                source()?.let { spec ->
                    InnerShadow(
                        radius = spec.radius,
                        offset = spec.offset,
                        color = spec.color,
                        alpha = spec.alpha,
                    )
                }
            }
        },
        layerBlock = layerBlock,
        onDrawSurface = onDrawSurface,
    )
}

actual fun isPressHighlightShaderSupported(): Boolean = isRuntimeShaderSupported()

actual fun capsuleShape(): Shape = ContinuousCapsule

actual fun continuousRoundedShape(
    topStart: Dp,
    topEnd: Dp,
    bottomEnd: Dp,
    bottomStart: Dp,
): Shape = ContinuousRoundedRectangle(
    topStart = CornerSize(topStart),
    topEnd = CornerSize(topEnd),
    bottomEnd = CornerSize(bottomEnd),
    bottomStart = CornerSize(bottomStart),
)

/**
 * 把共享层的 [GlassEffectScope] 调用转成 kyant 的 `BackdropEffectScope` 扩展函数。
 *
 * 同名方法会与接口方法冲突，所以用 `applyXxx` 这层薄壳转发。
 */
private class AndroidGlassEffectScope(
    private val target: BackdropEffectScope,
) : GlassEffectScope {
    override val size: Size get() = target.size

    override val density: Float get() = target.density

    override val fontScale: Float get() = target.fontScale

    override fun colorControls(brightness: Float, contrast: Float, saturation: Float) {
        target.applyColorControls(brightness, contrast, saturation)
    }

    override fun blur(radius: Float) {
        target.applyBlur(radius)
    }

    override fun lens(refractionHeight: Float, refractionAmount: Float, chromaticAberration: Boolean) {
        target.applyLens(refractionHeight, refractionAmount, chromaticAberration)
    }
}

private fun BackdropEffectScope.applyColorControls(brightness: Float, contrast: Float, saturation: Float) {
    colorControls(brightness = brightness, contrast = contrast, saturation = saturation)
}

private fun BackdropEffectScope.applyBlur(radius: Float) {
    blur(radius)
}

private fun BackdropEffectScope.applyLens(height: Float, amount: Float, chromatic: Boolean) {
    lens(height, amount, chromatic)
}

actual fun Modifier.pressHighlight(
    progress: () -> Float,
    position: (Size) -> Offset,
): Modifier = this.drawWithContent {
    val p = progress()
    if (p > 0f) {
        val activeShader = pressShader
        if (activeShader != null) {
            drawRect(Color.White.copy(0.06f * p), blendMode = BlendMode.Plus)
            val current = position(size)
            activeShader.apply {
                setFloatUniform("size", size.width, size.height)
                setColorUniform("color", Color.White.copy(0.12f * p))
                setFloatUniform("radius", size.minDimension * 1.2f)
                setFloatUniform(
                    "position",
                    current.x.coerceIn(0f, size.width),
                    current.y.coerceIn(0f, size.height),
                )
            }
            drawRect(ShaderBrush(activeShader.asComposeShader()), blendMode = BlendMode.Plus)
        } else {
            drawRect(Color.White.copy(0.25f * p), blendMode = BlendMode.Plus)
        }
    }
    drawContent()
}

private val pressShader: RuntimeShader? by lazy {
    if (isRuntimeShaderSupported()) {
        RuntimeShader(
            """
            uniform float2 size;
            layout(color) uniform half4 color;
            uniform float radius;
            uniform float2 position;

            half4 main(float2 coord) {
                float dist = distance(coord, position);
                float intensity = smoothstep(radius, radius * 0.5, dist);
                return color * intensity;
            }
            """.trimIndent()
        )
    } else {
        null
    }
}
