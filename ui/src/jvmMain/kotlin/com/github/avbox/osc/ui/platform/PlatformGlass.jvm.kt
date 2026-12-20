package com.github.avbox.osc.ui.platform

import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.Dp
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
import com.kyant.shapes.Capsule
import com.kyant.shapes.RoundedCornerStyle
import com.kyant.shapes.UnevenRoundedRectangle

/**
 * 桌面玻璃：与 Android 端转同一套 kyant backdrop（官方 desktop 变体）。
 *
 * 这里刻意不再手写"近似模糊"：桌面端的 Skiko 支持高斯模糊、颜色矩阵、
 * 折射 shader、环境高光/内阴影，之前用半透明面板替代会丢掉折射与高光层次，
 * 观感与手机端差异明显。
 */

actual fun isPlatformGlassSupported(): Boolean = isRenderEffectSupported()

/** 桌面端鼠标滚轮不派发 nestedScroll，位移永远累积不到阈值，顶栏毛玻璃必须常驻。 */
actual fun platformTopBarChromeAlwaysOn(): Boolean = true

/** 桌面端内容延伸到导航胶囊后面：背幕有内容流动，玻璃模糊才看得出。 */
actual fun platformGlassContentOverlapsNavbar(): Boolean = true

/** 与手机端同一套导航排版：标签沿用 labelSmall 设计值。 */
actual fun platformNavLabelScale(): Float = 1f

/** 与手机端一致，图标 24dp；放大后会顶出 56dp 槽位并压到玻璃边缘。 */
actual fun platformNavIconDp(): Int = 24

/**
 * @param backdrop 采样源（单个录制层，或合并后的合成层）
 * @param layer 只有单层录制才有；`platformLayerBackdrop` 用它做录制挂载
 */
internal class DesktopGlassBackdrop(
    val backdrop: Backdrop,
    val layer: LayerBackdrop? = null,
) : GlassBackdrop

private fun GlassBackdrop.sourceOrNull(): Backdrop? = (this as? DesktopGlassBackdrop)?.backdrop

private fun GlassBackdrop.layerOrNull(): LayerBackdrop? = (this as? DesktopGlassBackdrop)?.layer

@Composable
actual fun rememberPlatformLayerBackdrop(onDraw: (ContentDrawScope.() -> Unit)?): GlassBackdrop {
    val layer = if (onDraw != null) {
        rememberLayerBackdrop(onDraw = onDraw)
    } else {
        rememberLayerBackdrop()
    }
    return DesktopGlassBackdrop(layer, layer)
}

actual fun emptyGlassBackdrop(): GlassBackdrop = DesktopGlassBackdrop(emptyBackdrop())

@Composable
actual fun rememberPlatformCombinedBackdrop(
    first: GlassBackdrop,
    second: GlassBackdrop,
): GlassBackdrop {
    val a = first.sourceOrNull()
    val b = second.sourceOrNull()
    if (a == null || b == null) return if (a != null) first else second
    return DesktopGlassBackdrop(rememberCombinedBackdrop(a, b))
}

actual fun Modifier.platformLayerBackdrop(
    backdrop: GlassBackdrop,
    recordBounds: ((Size) -> Rect?)?,
    pauseRecording: () -> Boolean,
): Modifier {
    val layer = backdrop.layerOrNull() ?: return this
    // 官方 desktop 变体没有 fork 里的 recordBounds/pauseRecording 扩展；
    // 桌面窗口尺寸有限，直接全量录制即可。
    return this.layerBackdrop(layer)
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
        effects = { DesktopGlassEffectScope(this).effects() },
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

actual fun capsuleShape(): Shape = Capsule()

actual fun continuousRoundedShape(
    topStart: Dp,
    topEnd: Dp,
    bottomEnd: Dp,
    bottomStart: Dp,
): Shape = UnevenRoundedRectangle(
    topStart = topStart,
    topEnd = topEnd,
    bottomEnd = bottomEnd,
    bottomStart = bottomStart,
    style = RoundedCornerStyle.Continuous,
)

actual fun isPressHighlightShaderSupported(): Boolean = isRuntimeShaderSupported()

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
            """.trimIndent(),
        )
    } else {
        null
    }
}

/** 共享层接口 → kyant `BackdropEffectScope` 的薄壳（同名方法会冲突，故加 apply 前缀）。 */
private class DesktopGlassEffectScope(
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
