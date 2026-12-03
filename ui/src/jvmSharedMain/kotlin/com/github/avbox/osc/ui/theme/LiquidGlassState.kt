package com.github.avbox.osc.ui.theme

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.github.avbox.osc.util.KVKeys
import com.github.avbox.osc.util.KV

object LiquidGlassState {

    const val DEFAULT_BLUR_DP = GLASS_DEFAULT_BLUR_DP
    const val DEFAULT_DISTORTION_DP = GLASS_DEFAULT_DISTORTION_DP
    const val DEFAULT_TRANSLUCENCY = GLASS_DEFAULT_TRANSLUCENCY
    const val DEFAULT_DISPERSION = GLASS_DEFAULT_DISPERSION
    val BLUR_RANGE: ClosedFloatingPointRange<Float> = 0f..40f
    val DISTORTION_RANGE: ClosedFloatingPointRange<Float> = 0f..30f
    val TRANSLUCENCY_RANGE: ClosedFloatingPointRange<Float> = 0f..1f

    private var current by mutableStateOf(load())

    val config: LiquidGlassConfig get() = current

    /** 当前参数命中的预设；手调过就不再等于任何一档，落回 [LiquidGlassPreset.CUSTOM]。 */
    val preset: LiquidGlassPreset get() = LiquidGlassPreset.of(current)

    private fun load(): LiquidGlassConfig = LiquidGlassConfig(
        navbarEnabled = KV.get(KVKeys.LIQUID_GLASS_NAVBAR, true),
        controlsEnabled = KV.get(KVKeys.LIQUID_GLASS_CONTROLS, true),
        blurDp = KV.get(KVKeys.LIQUID_GLASS_BLUR, DEFAULT_BLUR_DP),
        distortionDp = KV.get(KVKeys.LIQUID_GLASS_DISTORTION, DEFAULT_DISTORTION_DP),
        translucency = KV.get(KVKeys.LIQUID_GLASS_TRANSLUCENCY, DEFAULT_TRANSLUCENCY),
        dispersion = KV.get(KVKeys.LIQUID_GLASS_DISPERSION, DEFAULT_DISPERSION),
    )

    var navbarEnabled: Boolean
        get() = current.navbarEnabled
        set(value) {
            KV.put(KVKeys.LIQUID_GLASS_NAVBAR, value)
            current = current.copy(navbarEnabled = value)
        }

    var controlsEnabled: Boolean
        get() = current.controlsEnabled
        set(value) {
            KV.put(KVKeys.LIQUID_GLASS_CONTROLS, value)
            current = current.copy(controlsEnabled = value)
        }

    var blurDp: Float
        get() = current.blurDp
        set(value) {
            KV.put(KVKeys.LIQUID_GLASS_BLUR, value)
            current = current.copy(blurDp = value)
        }

    var distortionDp: Float
        get() = current.distortionDp
        set(value) {
            KV.put(KVKeys.LIQUID_GLASS_DISTORTION, value)
            current = current.copy(distortionDp = value)
        }

    var translucency: Float
        get() = current.translucency
        set(value) {
            KV.put(KVKeys.LIQUID_GLASS_TRANSLUCENCY, value)
            current = current.copy(translucency = value)
        }

    var dispersion: Boolean
        get() = current.dispersion
        set(value) {
            KV.put(KVKeys.LIQUID_GLASS_DISPERSION, value)
            current = current.copy(dispersion = value)
        }

    /** 套用某一档预设（一次写满四项参数 + 落 KV）；[LiquidGlassPreset.CUSTOM] 没有固定取值，直接忽略。 */
    fun applyPreset(preset: LiquidGlassPreset) {
        val params = preset.params ?: return
        blurDp = params.blurDp
        distortionDp = params.distortionDp
        translucency = params.translucency
        dispersion = params.dispersion
    }

    fun restoreDefaults() {
        applyPreset(LiquidGlassPreset.QUALITY)
    }
}
