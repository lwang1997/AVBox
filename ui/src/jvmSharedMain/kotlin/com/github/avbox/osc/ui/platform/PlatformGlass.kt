package com.github.avbox.osc.ui.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp

/**
 * 玻璃（backdrop）接缝。
 *
 * Android 的毛玻璃靠 `RenderEffect` 采样窗口/图层像素，是 Android 12+ 独占能力；
 * 桌面端（Skia）没有等价管线，上游 Windows 版也没有这套视觉 —— 所以这里描述的是
 * "语义"而不是某套具体实现：
 *
 * - Android：转调 `:libs:backdrop` + `capsule`，与原实现逐参数 1:1（观感零变化）
 * - 桌面：半透明面板 + 阴影 + 高光边框近似，不做实时背景模糊
 *
 * 共享代码只使用本文件的 API，不再直接依赖 `com.kyant.*`。
 */

/** 玻璃特效是否可用。Android 12+ 为 true；桌面端始终为 true（Skia ImageFilter 自研模糊） */
expect fun isPlatformGlassSupported(): Boolean

/**
 * 顶栏毛玻璃是否常驻（不等「内容滚到顶栏下方」再淡入）。
 *
 * 桌面端鼠标滚轮不走 nestedScroll，靠滚动位移累积永远等不到触发条件，
 * 所以桌面固定显示；滚到顶部时背后是页面背景，模糊出来与纯色观感一致。
 */
expect fun platformTopBarChromeAlwaysOn(): Boolean

/**
 * 玻璃导航时页面内容是否延伸到导航条后面（true 才有东西可被模糊）。
 * 桌面端 true：底部悬浮胶囊需要背后有内容流过才能看出玻璃；
 * 手机端 false：保持内容避让，避免遮挡。
 */
expect fun platformGlassContentOverlapsNavbar(): Boolean

/**
 * 导航 tab 标签的字号缩放。
 *
 * 手机端 density≈2.5~3，11sp 的 labelSmall 相对屏宽已经够看；桌面 density=1，
 * 同样 11sp 在大窗口里明显偏小 → 缩放 1.35 倍保证可读。
 */
expect fun platformNavLabelScale(): Float

/**
 * 导航 tab 图标边长（dp）。
 *
 * 手机端 24dp 落在 ~3x 屏幕上，线条有 4~5 个物理像素，抗锯齿后仍然锐利；
 * 桌面 density=1 时同样的 24dp 只有 1~2 像素线宽，被抗锯齿稀释成浅灰（"看不清"的根因）。
 */
expect fun platformNavIconDp(): Int

/** 背景快照句柄（Android = GraphicsLayer 录制的图层；桌面端为空壳） */
interface GlassBackdrop

/**
 * 创建一层"可被玻璃采样的背景"。
 *
 * @param onDraw 录制内容。null 表示录制该节点的绘制内容本身（`drawContent()`）。
 */
@Composable
expect fun rememberPlatformLayerBackdrop(onDraw: (ContentDrawScope.() -> Unit)? = null): GlassBackdrop

/** 空背景：不采样任何内容，但保留面板本身的高光/阴影/表面着色 */
expect fun emptyGlassBackdrop(): GlassBackdrop

/** 合并两层背景，用于"玻璃叠玻璃"（如导航条浮在页面玻璃之上） */
@Composable
expect fun rememberPlatformCombinedBackdrop(
    first: GlassBackdrop,
    second: GlassBackdrop,
): GlassBackdrop

/** 把某个布局节点标记为背景录制源，供后续 [platformDrawBackdrop] 采样 */
expect fun Modifier.platformLayerBackdrop(
    backdrop: GlassBackdrop,
    recordBounds: ((Size) -> Rect?)? = null,
    pauseRecording: () -> Boolean = { false },
): Modifier

/**
 * 特效作用域。方法名与 Android 侧的实现保持同名同参，便于逐行对照。
 */
interface GlassEffectScope : Density {
    val size: Size

    fun colorControls(brightness: Float = 0f, contrast: Float = 1f, saturation: Float = 1f)

    fun blur(radius: Float)

    fun lens(
        refractionHeight: Float,
        refractionAmount: Float,
        chromaticAberration: Boolean = false,
    )
}

/** 边缘高光（玻璃上沿的细亮线） */
@Immutable
data class GlassHighlight(
    val width: Dp = 0.5.dp,
    val alpha: Float = 1f,
) {
    companion object {
        val Default = GlassHighlight()
    }
}

@Immutable
data class GlassShadow(
    val radius: Dp = 24.dp,
    val offset: DpOffset = DpOffset(0.dp, 4.dp),
    val color: Color = Color.Black.copy(alpha = 0.1f),
    val alpha: Float = 1f,
) {
    companion object {
        val Default = GlassShadow()
    }
}

@Immutable
data class GlassInnerShadow(
    val radius: Dp = 24.dp,
    val offset: DpOffset = DpOffset(0.dp, 24.dp),
    val color: Color = Color.Black.copy(alpha = 0.15f),
    val alpha: Float = 1f,
) {
    companion object {
        val Default = GlassInnerShadow()
    }
}

/**
 * 画一块玻璃面板。
 *
 * @param fallbackColor 玻璃不可用（或桌面端）时的底色
 * @param effects 采样后的特效链，顺序敏感：颜色控制 → 模糊 → 折射
 * @param layerBlock 面板自身的图层变换（按压缩放等）
 * @param onDrawSurface 面板表面叠加绘制（半透明着色）
 */
expect fun Modifier.platformDrawBackdrop(
    backdrop: GlassBackdrop,
    shape: () -> Shape,
    effects: GlassEffectScope.() -> Unit,
    fallbackColor: Color = Color.Transparent,
    highlight: (() -> GlassHighlight?)? = { GlassHighlight.Default },
    shadow: (() -> GlassShadow?)? = null,
    innerShadow: (() -> GlassInnerShadow?)? = null,
    layerBlock: (GraphicsLayerScope.() -> Unit)? = null,
    onDrawSurface: (DrawScope.() -> Unit)? = null,
    /**
     * [onDrawSurface] 是否垫在内容之下（默认 false = 盖在内容之上）。
     *
     * 盖在内容之上是玻璃面板的常规做法（表面着色压住底下的模糊，才有"玻璃"质感），
     * 但侧边导航这类**背后没有内容可模糊**的场景会把整层 tab 图标和文字一起冲淡到看不清，
     * 此时传 true 让表面色当底色用。
     */
    surfaceBehindContent: Boolean = false,
): Modifier

/** 连续圆角（"曲率连续"的胶囊矩形）：Android 用 capsule 库，桌面退回普通圆角 */
expect fun capsuleShape(): Shape

expect fun continuousRoundedShape(
    topStart: Dp,
    topEnd: Dp,
    bottomEnd: Dp,
    bottomStart: Dp,
): Shape

/** 四角相同的连续圆角 */
fun continuousRoundedShape(all: Dp): Shape = continuousRoundedShape(all, all, all, all)

/** 按压高光是否走 RuntimeShader（Android 13+）；false 时退化为纯色叠加 */
expect fun isPressHighlightShaderSupported(): Boolean

/** 按压高光：位置跟随手指的径向亮斑。position 拿到的是当前绘制区尺寸 */
expect fun Modifier.pressHighlight(
    progress: () -> Float,
    position: (Size) -> androidx.compose.ui.geometry.Offset,
): Modifier

/** 常用阴影预设，避免调用方各写一份魔法数值 */
object GlassDefaults {
    val ShadowLight = GlassShadow(radius = 8.dp, color = Color.Black.copy(alpha = 0.1f))
    val ShadowDark = GlassShadow(radius = 8.dp, color = Color.Black.copy(alpha = 0.2f))
}
