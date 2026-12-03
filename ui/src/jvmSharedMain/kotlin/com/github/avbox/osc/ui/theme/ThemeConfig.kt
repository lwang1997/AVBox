package com.github.avbox.osc.ui.theme

// 星号导入是必须的：Res.string.xxx 是生成在资源包里的扩展属性，单导入 Res 拿不到
import com.github.avbox.ui.resources.*
import org.jetbrains.compose.resources.StringResource
import com.materialkolor.PaletteStyle

object ThemeSource {
    const val SYSTEM = 0

    const val CUSTOM = 1
}

object ThemeMode {
    const val FOLLOW_SYSTEM = 0
    const val LIGHT = 1
    const val DARK = 2
}

data class ThemeConfig(
    val source: Int,
    val mode: Int,
    val seedArgb: Int,
    val style: PaletteStyle,
    val pureBlack: Boolean,
)

private val SeedRedArgb: Int = 0xFFD02020.toInt()

val DefaultSeedArgb: Int = SeedRedArgb

val DefaultPaletteStyle: PaletteStyle = PaletteStyle.TonalSpot

val PresetSeeds: List<Pair<StringResource, Int>> = listOf(
    Res.string.theme_seed_red to SeedRedArgb,
    Res.string.theme_seed_orange to 0xFFE07A00.toInt(),
    Res.string.theme_seed_yellow to 0xFFB08000.toInt(),
    Res.string.theme_seed_green to 0xFF208040.toInt(),
    Res.string.theme_seed_cyan to 0xFF008080.toInt(),
    Res.string.theme_seed_blue to 0xFF1B6EF3.toInt(),
    Res.string.theme_seed_purple to 0xFF6750A4.toInt(),
    Res.string.theme_seed_pink to 0xFFB04080.toInt(),
)

val PaletteStyles: List<Pair<PaletteStyle, StringResource>> = listOf(
    PaletteStyle.TonalSpot to Res.string.theme_style_tonal_spot,
    PaletteStyle.Vibrant to Res.string.theme_style_vibrant,
    PaletteStyle.Expressive to Res.string.theme_style_expressive,
    PaletteStyle.Neutral to Res.string.theme_style_neutral,
    PaletteStyle.Monochrome to Res.string.theme_style_monochrome,
    PaletteStyle.Fidelity to Res.string.theme_style_fidelity,
    PaletteStyle.Content to Res.string.theme_style_content,
    PaletteStyle.Rainbow to Res.string.theme_style_rainbow,
    PaletteStyle.FruitSalad to Res.string.theme_style_fruit_salad,
)
