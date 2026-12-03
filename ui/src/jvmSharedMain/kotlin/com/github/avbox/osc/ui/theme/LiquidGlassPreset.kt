package com.github.avbox.osc.ui.theme

/** 玻璃效果的四项参数，预设与用户手调都归一到这个形态，便于判等。 */
data class LiquidGlassParams(
    val blurDp: Float,
    val distortionDp: Float,
    val translucency: Float,
    val dispersion: Boolean,
)

const val GLASS_DEFAULT_BLUR_DP = 5f
const val GLASS_DEFAULT_DISTORTION_DP = 30f
const val GLASS_DEFAULT_TRANSLUCENCY = 0.5f
const val GLASS_DEFAULT_DISPERSION = true

/**
 * 液态玻璃的性能预设。
 *
 * 三档的差别只落在四项效果参数上，不改渲染结构 —— 渲染侧的省电是参数驱动的：
 * - `lens()` 在 `refractionHeight <= 0 || refractionAmount <= 0` 时直接 return
 *   （`libs/backdrop/.../effects/Lens.kt:24`），所以「扭曲 = 0」等于**整条折射 runtime shader 不创建**；
 * - `chromaticAberration = true` 走 `RoundedRectRefractionWithDispersionShaderString`，一像素采 7 段光谱，
 *   关掉后回到普通折射的单次采样；
 * - `blur()` 在 `radius <= 0` 时直接 return，模糊为 0 时连 RenderEffect 层都不挂。
 *
 * 因此 [SMOOTH] = 模糊 + 调色两件，折射与色散两处 shader 全部消失，是"仍保留玻璃观感"里的最省档；
 * 再往下就只能用效果开关把玻璃整个换成不透明 surface（底部导航 / 应用控件）。
 */
enum class LiquidGlassPreset(val params: LiquidGlassParams?) {

    /** 画质优先 = 项目默认值。 */
    QUALITY(
        LiquidGlassParams(
            blurDp = GLASS_DEFAULT_BLUR_DP,
            distortionDp = GLASS_DEFAULT_DISTORTION_DP,
            translucency = GLASS_DEFAULT_TRANSLUCENCY,
            dispersion = GLASS_DEFAULT_DISPERSION,
        )
    ),

    /** 均衡：关掉最贵的边缘色散，扭曲减半。 */
    BALANCED(
        LiquidGlassParams(
            blurDp = GLASS_DEFAULT_BLUR_DP,
            distortionDp = 15f,
            translucency = GLASS_DEFAULT_TRANSLUCENCY,
            dispersion = false,
        )
    ),

    /** 流畅：扭曲归零 ⇒ 不创建折射 shader；色散随之失效；通透度略升补偿少掉的折射。 */
    SMOOTH(
        LiquidGlassParams(
            blurDp = GLASS_DEFAULT_BLUR_DP,
            distortionDp = 0f,
            translucency = 0.6f,
            dispersion = false,
        )
    ),

    /** 用户手调过参数、与三档都不完全相等。没有自己的取值。 */
    CUSTOM(null),
    ;

    fun matches(config: LiquidGlassConfig): Boolean {
        val target = params ?: return false
        return target.blurDp == config.blurDp &&
            target.distortionDp == config.distortionDp &&
            target.translucency == config.translucency &&
            target.dispersion == config.dispersion
    }

    companion object {

        /** 设置页可选择的三档（`CUSTOM` 只作为命中态追加，不作为选项）。 */
        val selectable: List<LiquidGlassPreset> = listOf(QUALITY, BALANCED, SMOOTH)

        /** 与 [config] 完全一致的那一档；都不一致即「自定义」。 */
        fun of(config: LiquidGlassConfig): LiquidGlassPreset =
            selectable.firstOrNull { it.matches(config) } ?: CUSTOM
    }
}
