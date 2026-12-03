package com.github.avbox.osc.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiquidGlassPresetTest {

    private fun config(
        blurDp: Float = LiquidGlassState.DEFAULT_BLUR_DP,
        distortionDp: Float = LiquidGlassState.DEFAULT_DISTORTION_DP,
        translucency: Float = LiquidGlassState.DEFAULT_TRANSLUCENCY,
        dispersion: Boolean = LiquidGlassState.DEFAULT_DISPERSION,
    ) = LiquidGlassConfig(
        navbarEnabled = true,
        controlsEnabled = true,
        blurDp = blurDp,
        distortionDp = distortionDp,
        translucency = translucency,
        dispersion = dispersion,
    )

    @Test
    fun qualityPreset_isExactlyTheDefaults() {
        val params = requireNotNull(LiquidGlassPreset.QUALITY.params)
        assertEquals(LiquidGlassState.DEFAULT_BLUR_DP, params.blurDp, 0f)
        assertEquals(LiquidGlassState.DEFAULT_DISTORTION_DP, params.distortionDp, 0f)
        assertEquals(LiquidGlassState.DEFAULT_TRANSLUCENCY, params.translucency, 0f)
        assertEquals(LiquidGlassState.DEFAULT_DISPERSION, params.dispersion)
        assertEquals(LiquidGlassPreset.QUALITY, LiquidGlassPreset.of(config()))
    }

    @Test
    fun smoothPreset_killsRefractionAndDispersion() {
        val params = requireNotNull(LiquidGlassPreset.SMOOTH.params)
        // lens() 在 refraction <= 0 时直接 return ⇒ 折射 shader 整条不创建
        assertEquals(0f, params.distortionDp, 0f)
        // 色散是 7 段光谱采样，SMOOTH 档必须关
        assertFalse(params.dispersion)
        // 模糊仍保留，不能为 0（否则玻璃退化成纯色板）
        assertTrue(params.blurDp > 0f)
    }

    @Test
    fun balancedPreset_keepsBlurButDropsDispersion() {
        val params = requireNotNull(LiquidGlassPreset.BALANCED.params)
        assertTrue(params.distortionDp > 0f)
        assertTrue(params.distortionDp < LiquidGlassState.DEFAULT_DISTORTION_DP)
        assertFalse(params.dispersion)
    }

    @Test
    fun eachPreset_isRecognisedByItsOwnParams() {
        LiquidGlassPreset.selectable.forEach { preset ->
            val params = requireNotNull(preset.params)
            val matched = LiquidGlassPreset.of(
                config(
                    blurDp = params.blurDp,
                    distortionDp = params.distortionDp,
                    translucency = params.translucency,
                    dispersion = params.dispersion,
                )
            )
            assertEquals(preset, matched)
        }
    }

    @Test
    fun anyManualTweak_fallsBackToCustom() {
        assertEquals(
            LiquidGlassPreset.CUSTOM,
            LiquidGlassPreset.of(config(blurDp = LiquidGlassState.DEFAULT_BLUR_DP + 1f)),
        )
        assertEquals(
            LiquidGlassPreset.CUSTOM,
            LiquidGlassPreset.of(config(distortionDp = 12f)),
        )
        assertEquals(
            LiquidGlassPreset.CUSTOM,
            LiquidGlassPreset.of(config(translucency = 0.8f)),
        )
    }

    @Test
    fun customPreset_hasNoParamsAndIsNotSelectable() {
        assertNull(LiquidGlassPreset.CUSTOM.params)
        assertFalse(LiquidGlassPreset.selectable.contains(LiquidGlassPreset.CUSTOM))
        assertFalse(LiquidGlassPreset.CUSTOM.matches(config()))
        assertEquals(3, LiquidGlassPreset.selectable.size)
    }

    @Test
    fun presetsAreDistinct() {
        val seen = LiquidGlassPreset.selectable.map { requireNotNull(it.params) }
        assertEquals(seen.size, seen.toSet().size)
    }
}
