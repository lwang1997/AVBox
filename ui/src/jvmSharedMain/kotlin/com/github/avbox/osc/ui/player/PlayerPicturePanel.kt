package com.github.avbox.osc.ui.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import com.github.avbox.osc.player.effect.PictureEffectUnavailableReason
import com.github.avbox.osc.player.effect.PicturePreset
import com.github.avbox.osc.player.effect.PictureProfile
import com.github.avbox.osc.player.effect.anime4k.Anime4kMode
import com.github.avbox.osc.player.effect.anime4k.Anime4kSettings
import com.github.avbox.osc.player.state.PictureParamsState
import java.util.Locale
import com.github.avbox.ui.resources.*
import org.jetbrains.compose.resources.stringResource
import org.jetbrains.compose.resources.StringResource

@Composable
fun PictureParams(state: PictureParamsState) {
    var tuning by remember(state) { mutableStateOf(state.tuning) }
    var comparing by remember(state) { mutableStateOf(state.comparing) }
    // 面板内的即时反馈：宿主重建 state 有延迟/被复用（桌面播放器）时，开关也能立刻变化
    var anime4kEnabled by remember(state) { mutableStateOf(state.anime4kEnabled) }
    var anime4kDeblur by remember(state) { mutableStateOf(state.anime4kDeblur) }
    var anime4kMode by remember(state) { mutableStateOf(state.anime4kMode) }
    Column(Modifier.fillMaxWidth()) {
        state.unavailableReason.hintRes()?.let { hintRes ->
            Text(
                text = stringResource(hintRes),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = playerTextSize(18f),
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(playerDim(15f)))
        }
        ParamsSection(Res.string.player_picture_preset, Res.drawable.player_ic_params_preset) {
            PresetPills(state)
        }
        ParamsCard {
            ParamsSwitchRow(
                label = stringResource(Res.string.player_anime4k_title),
                iconRes = Res.drawable.ic_play_anime4k,
                checked = anime4kEnabled,
                onCheckedChange = {
                    anime4kEnabled = it
                    state.onAnime4kToggled(it)
                },
                valueText = state.anime4kTierText,
            )
            if (anime4kEnabled) {
                // 与链共用判据：真人模式忽略去模糊，UI 同步隐藏以免误导与空重启。
                if (Anime4kSettings.deblurApplicable(anime4kMode)) {
                    ParamsSwitchRow(
                        label = stringResource(Res.string.player_anime4k_deblur),
                        checked = anime4kDeblur,
                        onCheckedChange = {
                            anime4kDeblur = it
                            state.onAnime4kDeblurToggled(it)
                        },
                    )
                }
                ParamsInnerDivider()
                Anime4kModePills(anime4kMode) {
                    anime4kMode = it
                    state.onAnime4kModeChanged(it)
                }
                var sharpen by remember(state) { mutableStateOf(state.anime4kSharpen) }
                ParamsSubHeader(
                    label = stringResource(Res.string.player_anime4k_sharpen),
                    valueText = String.format(Locale.US, "%.2f", sharpen),
                )
                Slider(
                    value = sharpen,
                    onValueChange = {
                        sharpen = it
                        state.onAnime4kSharpenChanged(it)
                    },
                    valueRange = 0f..1f,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (anime4kMode == Anime4kMode.RealMovie) {
                    Spacer(Modifier.height(playerDim(8f)))
                    Text(
                        text = stringResource(Res.string.player_anime4k_sharpen_real_movie_hint),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = playerTextSize(18f),
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            if (state.anime4kUnavailable) {
                Spacer(Modifier.height(playerDim(15f)))
                Text(
                    text = stringResource(Res.string.player_anime4k_unavailable),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = playerTextSize(18f),
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        if (state.preset.adjustable) {
            ParamsCard {
                TuningSlider(
                    Res.string.player_picture_saturation,
                    tuning.saturation,
                    PictureProfile.MIN_SATURATION..PictureProfile.MAX_SATURATION,
                    "%.2f",
                ) {
                    tuning = tuning.copy(saturation = it)
                    state.onTuningChanged(tuning)
                }
                TuningSlider(
                    Res.string.player_picture_contrast,
                    tuning.contrast,
                    PictureProfile.MIN_CONTRAST..PictureProfile.MAX_CONTRAST,
                    "%.2f",
                ) {
                    tuning = tuning.copy(contrast = it)
                    state.onTuningChanged(tuning)
                }
                TuningSlider(
                    Res.string.player_picture_brightness,
                    tuning.brightness,
                    PictureProfile.MIN_BRIGHTNESS..PictureProfile.MAX_BRIGHTNESS,
                    "%+.3f",
                ) {
                    tuning = tuning.copy(brightness = it)
                    state.onTuningChanged(tuning)
                }
                TuningSlider(
                    Res.string.player_picture_gamma,
                    tuning.gamma,
                    PictureProfile.MIN_GAMMA..PictureProfile.MAX_GAMMA,
                    "%.2f",
                ) {
                    tuning = tuning.copy(gamma = it)
                    state.onTuningChanged(tuning)
                }
                TuningSlider(
                    Res.string.player_picture_hue,
                    tuning.hue,
                    PictureProfile.MIN_HUE..PictureProfile.MAX_HUE,
                    "%+.0f",
                ) {
                    tuning = tuning.copy(hue = it)
                    state.onTuningChanged(tuning)
                }
                TuningSlider(
                    Res.string.player_picture_temperature,
                    tuning.temperature,
                    PictureProfile.MIN_TEMPERATURE..PictureProfile.MAX_TEMPERATURE,
                    "%+.0f",
                ) {
                    tuning = tuning.copy(temperature = it)
                    state.onTuningChanged(tuning)
                }
                TuningSlider(
                    Res.string.player_picture_sharpness,
                    tuning.sharpness,
                    PictureProfile.MIN_SHARPNESS..PictureProfile.MAX_SHARPNESS,
                    "%.2f",
                ) {
                    tuning = tuning.copy(sharpness = it)
                    state.onTuningChanged(tuning)
                }
                TuningSlider(
                    Res.string.player_picture_shadow,
                    tuning.shadowLift,
                    PictureProfile.MIN_SHADOW_LIFT..PictureProfile.MAX_SHADOW_LIFT,
                    "%.2f",
                ) {
                    tuning = tuning.copy(shadowLift = it)
                    state.onTuningChanged(tuning)
                }
            }
        }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(playerDim(10f)),
        ) {
            if (state.compareSupported) {
                ParamsPill(
                    text = stringResource(Res.string.player_picture_compare),
                    selected = comparing,
                    onClick = {
                        val next = !comparing
                        comparing = next
                        state.onCompareChanged(next)
                    },
                    iconRes = Res.drawable.player_ic_params_compare,
                    modifier = Modifier.weight(1f),
                )
            }
            ParamsPill(
                text = stringResource(Res.string.player_picture_reset),
                selected = false,
                onClick = state.onReset,
                iconRes = Res.drawable.player_ic_params_reset,
                modifier = Modifier.weight(1f),
            )
        }
        val compareHintRes = when {
            !state.compareSupported -> null
            comparing -> Res.string.player_picture_compare_hint
            !anime4kEnabled && state.preset == PicturePreset.Original ->
                Res.string.player_picture_compare_empty
            else -> null
        }
        compareHintRes?.let { hintRes ->
            Spacer(Modifier.height(playerDim(10f)))
            Text(
                text = stringResource(hintRes),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = playerTextSize(18f),
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PresetPills(state: PictureParamsState) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(playerDim(10f)),
        verticalArrangement = Arrangement.spacedBy(playerDim(10f)),
    ) {
        PicturePreset.entries.forEach { preset ->
            ParamsPill(
                text = stringResource(preset.labelRes()),
                selected = state.preset == preset,
                onClick = { state.onPresetSelected(preset) },
                iconRes = if (preset == PicturePreset.Custom) Res.drawable.ic_edit else null,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Anime4kModePills(selected: Anime4kMode, onSelect: (Anime4kMode) -> Unit) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(playerDim(10f)),
        verticalArrangement = Arrangement.spacedBy(playerDim(10f)),
    ) {
        Anime4kMode.entries.forEach { mode ->
            ParamsPill(
                text = stringResource(mode.label),
                selected = selected == mode,
                onClick = { onSelect(mode) },
            )
        }
    }
    Spacer(Modifier.height(playerDim(10f)))
}

@Composable
private fun TuningSlider(
    labelRes: StringResource,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    format: String,
    onValueChange: (Float) -> Unit,
) {
    ParamsSubHeader(
        label = stringResource(labelRes),
        valueText = String.format(Locale.US, format, value),
    )
    Slider(
        value = value,
        onValueChange = onValueChange,
        valueRange = range,
        modifier = Modifier.fillMaxWidth(),
    )
    Spacer(Modifier.height(playerDim(10f)))
}

private fun PictureEffectUnavailableReason.hintRes(): StringResource? = when (this) {
    PictureEffectUnavailableReason.None -> null
    PictureEffectUnavailableReason.Tunneling -> Res.string.player_picture_unavailable_tunnel
    PictureEffectUnavailableReason.Hdr -> Res.string.player_picture_unavailable_hdr
    PictureEffectUnavailableReason.DecoderUnsupported -> Res.string.player_picture_unavailable_decoder
}

private fun PicturePreset.labelRes(): StringResource = when (this) {
    PicturePreset.Original -> Res.string.player_scale_origin
    PicturePreset.Natural -> Res.string.player_picture_preset_natural
    PicturePreset.Vivid -> Res.string.player_picture_preset_vivid
    PicturePreset.Clear -> Res.string.player_picture_preset_clear
    PicturePreset.Bright -> Res.string.player_picture_preset_bright
    PicturePreset.Cinema -> Res.string.player_picture_preset_cinema
    PicturePreset.Soft -> Res.string.player_picture_preset_soft
    PicturePreset.Warm -> Res.string.player_picture_preset_warm
    PicturePreset.Cool -> Res.string.player_picture_preset_cool
    PicturePreset.Comfort -> Res.string.player_picture_preset_comfort
    PicturePreset.Anime -> Res.string.player_picture_preset_anime
    PicturePreset.Sport -> Res.string.player_picture_preset_sport
    PicturePreset.Game -> Res.string.player_picture_preset_game
    PicturePreset.Custom -> Res.string.player_picture_preset_custom
}
