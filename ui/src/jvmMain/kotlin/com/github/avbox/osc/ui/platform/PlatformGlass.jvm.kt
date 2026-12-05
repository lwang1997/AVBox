package com.github.avbox.osc.ui.platform

import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.util.AppLog
import org.jetbrains.skia.ColorFilter
import org.jetbrains.skia.ColorMatrix as SkiaColorMatrix
import org.jetbrains.skia.FilterTileMode
import org.jetbrains.skia.ImageFilter

/**
 * 桌面端的真玻璃（backdrop blur 自研，对齐 Android 端 kyant backdrop 的观感）：
 *
 * 1. [platformLayerBackdrop] 挂在内容根上，用 `drawWithCache` 的 GraphicsLayer
 *    **每帧录制**下层内容（pauseRecording 支持抽屉打开时暂停重录）；
 * 2. [platformDrawBackdrop] 在玻璃面板上：把录制层按「根坐标 − 面板坐标」重放进
 *    面板私有的 blurLayer，对 blurLayer 施加 Skia `ImageFilter.makeBlur`
 *    （可链 colorMatrix 做 colorControls），再 drawLayer 画回来 —— 高斯模糊只
 *    作用于采样内容，面板自身内容/着色/高光画在其上不被模糊。
 *
 * 无采样源（empty backdrop）时退化为底色 + tint + 高光，与旧行为一致。
 */

/** 桌面玻璃采样源：录制层 + 录制根位置。 */
internal class DesktopGlassBackdrop(
    val onRecord: (ContentDrawScope.() -> Unit)? = null,
) : GlassBackdrop {
    /** drawWithCache 绘制期填充的背景层（obtainGraphicsLayer 的产物）。 */
    var layer: GraphicsLayer? = null

    var hasContent: Boolean = false

    /** 录制节点在窗口根坐标系中的位置。 */
    var rootOffset: Offset by mutableStateOf(Offset.Zero)
}

/** 「玻璃叠玻璃」的合并采样源：绘制时动态挑一个有内容的层。 */
internal class DesktopCombinedBackdrop(
    val first: GlassBackdrop,
    val second: GlassBackdrop,
) : GlassBackdrop

private fun sourceOf(backdrop: GlassBackdrop): DesktopGlassBackdrop? = when (backdrop) {
    is DesktopGlassBackdrop -> backdrop
    is DesktopCombinedBackdrop ->
        listOf(backdrop.first, backdrop.second)
            .filterIsInstance<DesktopGlassBackdrop>()
            .firstOrNull { it.hasContent }
            ?: (backdrop.first as? DesktopGlassBackdrop)
    else -> null
}

@Composable
actual fun rememberPlatformLayerBackdrop(onDraw: (ContentDrawScope.() -> Unit)?): GlassBackdrop =
    remember(onDraw) { DesktopGlassBackdrop(onDraw) }

actual fun emptyGlassBackdrop(): GlassBackdrop = DesktopGlassBackdrop()

@Composable
actual fun rememberPlatformCombinedBackdrop(
    first: GlassBackdrop,
    second: GlassBackdrop,
): GlassBackdrop = remember(first, second) { DesktopCombinedBackdrop(first, second) }

actual fun Modifier.platformLayerBackdrop(
    backdrop: GlassBackdrop,
    recordBounds: ((Size) -> Rect?)?,
    pauseRecording: () -> Boolean,
): Modifier {
    val desktop = backdrop as? DesktopGlassBackdrop ?: return this
    return this
        .onGloballyPositioned { desktop.rootOffset = it.positionInRoot() }
        .drawWithCache {
            val layer = obtainGraphicsLayer()
            desktop.layer = layer
            onDrawWithContent {
                if (!pauseRecording() || !desktop.hasContent) {
                    val outer = this
                    val outerCtx = outer.drawContext
                    layer.record(this, layoutDirection, IntSize(size.width.toInt(), size.height.toInt())) {
                        // record 块接收者的 canvas = 录制层画布。把外层 drawContext 临时切到该画布，
                        // outer.drawContent() 的内容才会落到 layer 上（否则画到屏幕 → 录制层为空）
                        val rec = this
                        val prevCanvas = outerCtx.canvas
                        val prevSize = outerCtx.size
                        val prevLd = outerCtx.layoutDirection
                        outerCtx.canvas = rec.drawContext.canvas
                        outerCtx.size = rec.drawContext.size
                        outerCtx.layoutDirection = rec.drawContext.layoutDirection
                        try {
                            val adapter = RecordContentDrawScope(rec) { outer.drawContent() }
                            desktop.onRecord?.invoke(adapter) ?: adapter.drawContent()
                        } finally {
                            outerCtx.canvas = prevCanvas
                            outerCtx.size = prevSize
                            outerCtx.layoutDirection = prevLd
                        }
                    }
                    desktop.hasContent = true
                }
                drawContent()
            }
        }
}

/** effects 收集器：colorControls 参数换算成 4x5 色彩矩阵。 */
internal class DesktopGlassEffectScope(
    override val size: Size,
    override val density: Float,
) : GlassEffectScope {

    var blurSigma: Float = 0f
        private set

    var colorMatrix: FloatArray? = null
        private set

    var matrixDirty: Boolean = false
        private set

    override var fontScale: Float = 1f

    override fun colorControls(brightness: Float, contrast: Float, saturation: Float) {
        if (brightness == 0f && contrast == 1f && saturation == 1f) return
        // 先 saturation 后 contrast+brightness（近似 kyant 的 colorControls 观感）
        var m = identityMatrix()
        if (saturation != 1f) m = multiply(saturationMatrix(saturation), m)
        if (contrast != 1f || brightness != 0f) m = multiply(contrastBrightnessMatrix(contrast, brightness), m)
        colorMatrix = m
        matrixDirty = true
    }

    override fun blur(radius: Float) {
        // radius 是 px（density=1 的桌面端 dp≈px）。Android 同 dp 值经 density 放大后 sigma 更大，
        // 桌面端直接取 radius 作 sigma 才能对齐 Android 的模糊强度（5dp → sigma 5px，肉眼可辨）
        blurSigma = radius.coerceAtLeast(0f)
    }

    override fun lens(refractionHeight: Float, refractionAmount: Float, chromaticAberration: Boolean) {
        // 桌面端不做折射，忽略（观感差异集中在按压瞬间的边缘弯曲）
    }

    fun skiaImageFilter(): ImageFilter? {
        if (blurSigma <= 0f && colorMatrix == null) return null
        val colorStep = colorMatrix?.let { matrix ->
            ImageFilter.makeColorFilter(ColorFilter.makeMatrix(SkiaColorMatrix(matrix)), null, null)
        }
        // 采样顺序：colorControls → blur（与 Android effects 顺序一致）
        return if (blurSigma > 0f) {
            ImageFilter.makeBlur(blurSigma, blurSigma, FilterTileMode.CLAMP, colorStep, null)
        } else {
            colorStep
        }
    }

    companion object {
        private fun identityMatrix() = floatArrayOf(
            1f, 0f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f, 0f,
            0f, 0f, 1f, 0f, 0f,
            0f, 0f, 0f, 1f, 0f,
        )

        private fun saturationMatrix(saturation: Float) = floatArrayOf(
            0.213f + 0.787f * saturation, 0.715f - 0.715f * saturation, 0.072f - 0.072f * saturation, 0f, 0f,
            0.213f - 0.213f * saturation, 0.715f + 0.285f * saturation, 0.072f - 0.072f * saturation, 0f, 0f,
            0.213f - 0.213f * saturation, 0.715f - 0.715f * saturation, 0.072f + 0.928f * saturation, 0f, 0f,
            0f, 0f, 0f, 1f, 0f,
        )

        private fun contrastBrightnessMatrix(contrast: Float, brightness: Float) = floatArrayOf(
            contrast, 0f, 0f, 0f, 255f * (brightness + (1f - contrast) * 0.5f),
            0f, contrast, 0f, 0f, 255f * (brightness + (1f - contrast) * 0.5f),
            0f, 0f, contrast, 0f, 255f * (brightness + (1f - contrast) * 0.5f),
            0f, 0f, 0f, 1f, 0f,
        )

        /** 4x5 色彩矩阵乘法：先作用 [a]，再作用 [b]。 */
        private fun multiply(b: FloatArray, a: FloatArray): FloatArray {
            val out = FloatArray(20)
            for (row in 0 until 4) {
                for (col in 0..4) {
                    var sum = 0f
                    for (k in 0 until 4) sum += b[row * 5 + k] * a[k * 5 + col]
                    if (col == 4) sum += b[row * 5 + 4]
                    out[row * 5 + col] = sum
                }
            }
            return out
        }
    }
}

private class GlassPanelState {
    var panelOffset: Offset by mutableStateOf(Offset.Zero)
}

/**
 * 把 record 块的 [DrawScope] 适配成 [ContentDrawScope]：DrawScope 成员委托给 record 块接收者
 * （canvas=录制层画布，density/size/layoutDirection 与外层一致），[drawContent] 转发外层原始内容。
 */
private class RecordContentDrawScope(
    base: DrawScope,
    private val contentAction: () -> Unit,
) : DrawScope by base, ContentDrawScope {
    override fun drawContent() {
        contentAction()
    }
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
    val resolvedShape = shape()
    val shadowSpec = shadow?.invoke()
    val highlightSpec = highlight?.invoke()
    val state = GlassPanelState()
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
    if (layerBlock != null) {
        modifier = modifier.graphicsLayer(block = layerBlock)
    }
    return modifier
        .onGloballyPositioned { state.panelOffset = it.positionInRoot() }
        .clip(resolvedShape)
        .drawWithCache {
            val effect = DesktopGlassEffectScope(size, density).apply(effects)
            val sampleFilter = effect.skiaImageFilter()
            val blurLayer = if (sampleFilter != null) obtainGraphicsLayer() else null
            blurLayer?.renderEffect = sampleFilter?.asComposeRenderEffect()
            onDrawWithContent {
                val src = sourceOf(backdrop)
                val srcLayer = src?.layer
                if (!PlatformGlassDiag.logged) {
                    PlatformGlassDiag.logged = true
                    AppLog.i(
                        "glass draw: src=" + (src != null) + " hasContent=" + (src?.hasContent == true) +
                            " layer=" + (srcLayer != null) + " blurLayer=" + (blurLayer != null) +
                            " filter=" + (sampleFilter != null)
                    )
                }
                // 表面色当底色用（侧边导航这类背后没内容的场景）：先铺底色再画内容，避免冲淡图标文字
                if (surfaceBehindContent) onDrawSurface?.invoke(this)
                if (blurLayer != null && srcLayer != null && src.hasContent) {
                    // 面板坐标 ↔ 根坐标对齐：把录制层整体平移后重放进 blurLayer
                    val dx = src.rootOffset.x - state.panelOffset.x
                    val dy = src.rootOffset.y - state.panelOffset.y
                    blurLayer.record(this, layoutDirection, IntSize(size.width.toInt(), size.height.toInt())) {
                        translate(dx, dy) { drawLayer(srcLayer) }
                    }
                    drawLayer(blurLayer)
                } else if (fallbackColor != Color.Transparent) {
                    drawRect(fallbackColor)
                }
                drawContent()
                if (!surfaceBehindContent) onDrawSurface?.invoke(this)
                if (highlightSpec != null && highlightSpec.alpha > 0f && highlightSpec.width > 0.dp) {
                    drawOutline(
                        outline = resolvedShape.createOutline(size, layoutDirection, this),
                        color = Color.White.copy(alpha = 0.28f * highlightSpec.alpha),
                        style = Stroke(width = highlightSpec.width.toPx()),
                    )
                }
            }
        }
}

// 桌面端不需要着色器：径向渐变就能画出同样的亮斑
actual fun isPressHighlightShaderSupported(): Boolean = true

/** 桌面端 Skia ImageFilter 恒可用（自研 blur 不依赖系统 API）。 */
actual fun isPlatformGlassSupported(): Boolean = true

/** 桌面端内容延伸到导航胶囊后面：背幕有内容流动，玻璃模糊才看得出。 */
actual fun platformGlassContentOverlapsNavbar(): Boolean = true

/** 桌面 density=1，导航标签 11sp 偏小 → 放大到可读尺寸。 */
actual fun platformNavLabelScale(): Float = 1.55f

/** 桌面 1x 渲染下细线图标被抗锯齿冲淡 → 图标放大到 30dp 保证笔画覆盖率。 */
actual fun platformNavIconDp(): Int = 30

/** 玻璃链路一次性诊断标记（定位采样失效后移除）。 */
private object PlatformGlassDiag {
    @Volatile
    var logged: Boolean = false
}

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
            brush = androidx.compose.ui.graphics.Brush.radialGradient(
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
