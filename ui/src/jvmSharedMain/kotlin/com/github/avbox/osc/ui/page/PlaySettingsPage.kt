package com.github.avbox.osc.ui.page

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.download.DownloadSettings
import com.github.avbox.osc.player.effect.anime4k.Anime4kMode
import com.github.avbox.osc.player.effect.anime4k.Anime4kTier
import com.github.avbox.osc.player.state.PlaybackSettingsState
import com.github.avbox.osc.ui.components.AVBoxAlertDialog
import com.github.avbox.osc.ui.components.AppTopBarScaffold
import com.github.avbox.osc.ui.components.LocalSheetDismiss
import com.github.avbox.osc.ui.components.LocalSheetDismissThen
import com.github.avbox.osc.ui.components.SettingsCard
import com.github.avbox.osc.ui.components.SettingsCardPosition
import com.github.avbox.osc.ui.components.SettingsGroup
import com.github.avbox.osc.ui.components.SettingsOptionMenuRow
import com.github.avbox.osc.ui.components.SettingsSliderRow
import com.github.avbox.osc.ui.components.SettingsSwitchRow
import com.github.avbox.osc.ui.components.TopBarActionBox
import com.github.avbox.osc.ui.settings.UiSettingsState
import com.github.avbox.ui.resources.*
import kotlin.math.roundToInt
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

private const val DecodeHard = "硬解码" // i18n: keep
private const val DecodeSoft = "软解码" // i18n: keep

private val Anime4kAutoWidths = intArrayOf(854, 960, 1280, 1920)

private fun autoWidthLabel(width: Int): String = when (width) {
    854 -> "480P"
    960 -> "540P"
    1280 -> "720P"
    1920 -> "1080P"
    else -> "$width"
}

@Composable
private fun scaleLabel(scale: Int): String = when (scale) {
    PlayerScreenScale.RATIO_16_9 -> "16:9"
    PlayerScreenScale.RATIO_4_3 -> "4:3"
    PlayerScreenScale.MATCH_PARENT -> stringResource(Res.string.player_scale_fill)
    PlayerScreenScale.ORIGINAL -> stringResource(Res.string.player_scale_origin)
    PlayerScreenScale.CENTER_CROP -> stringResource(Res.string.player_scale_crop)
    else -> stringResource(Res.string.common_default)
}

@Composable
fun PlaySettingsScreen(
    onNavigateBack: () -> Unit,
    platform: PlaySettingsPlatform = PlaySettingsPlatform(),
) {
    val config = PlaybackSettingsState.config
    var showPrewarmWarning by remember { mutableStateOf(false) }
    var sliderPreloadDuration by remember(config.preloadDuration) { mutableStateOf(config.preloadDuration) }
    var sliderCacheSize by remember(config.exoCacheSizeMb) { mutableStateOf(config.exoCacheSizeMb) }

    val listState = rememberScrollState()
    AppTopBarScaffold(
        titleContent = {
            Text(
                text = stringResource(Res.string.settings_play),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        },
        navigationIcon = {
            TopBarActionBox(Res.drawable.ic_arrow_left, stringResource(Res.string.common_back), onClick = onNavigateBack)
        },
    ) { topPad, _ ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(listState)
                .padding(horizontal = 16.dp)
                .padding(bottom = 8.dp),
        ) {
            Spacer(Modifier.height(topPad + 8.dp))

            val playerTypes = platform.kernelTypes.sortedDescending()
            val currentPlayType = if (playerTypes.contains(config.playType)) {
                config.playType
            } else {
                PlaySettingsPlatform.DEFAULT_KERNEL
            }
            val mobile = platform.mobileOnlyOptions
            SettingsGroup(title = stringResource(Res.string.settings_group_play_picture)) {
                if (mobile) {
                SettingsCard(SettingsCardPosition.FIRST) {
                    SettingsOptionMenuRow(
                        title = stringResource(Res.string.settings_play_kernel),
                        leadingIconRes = Res.drawable.ic_play_kernel,
                        valueText = platform.kernelName(currentPlayType),
                        options = playerTypes.map { platform.kernelName(it) },
                        selectedIndex = playerTypes.indexOf(currentPlayType).coerceAtLeast(0),
                        onSelect = { idx -> PlaybackSettingsState.playType = playerTypes[idx] },
                    )
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    SettingsOptionMenuRow(
                        title = stringResource(Res.string.settings_play_render),
                        leadingIconRes = Res.drawable.ic_play_render,
                        valueText = renderName(config.playRender),
                        options = listOf("SurfaceView", "TextureView"),
                        selectedIndex = 1 - config.playRender,
                        onSelect = { idx ->
                            val render = 1 - idx
                            if (render == 0 && config.playTunnel) PlaybackSettingsState.playTunnel = false
                            PlaybackSettingsState.playRender = render
                        },
                    )
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    val scaleLabels = PlayerScreenScale.all.map { scaleLabel(it) }
                    SettingsOptionMenuRow(
                        title = stringResource(Res.string.settings_play_scale),
                        leadingIconRes = Res.drawable.ic_play_scale,
                        valueText = scaleLabels[PlayerScreenScale.all.indexOf(config.playScale).coerceAtLeast(0)],
                        options = scaleLabels,
                        selectedIndex = PlayerScreenScale.all.indexOf(config.playScale).coerceAtLeast(0),
                        onSelect = { idx -> PlaybackSettingsState.playScale = PlayerScreenScale.all[idx] },
                    )
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    val codec = config.exoDecode
                    val decodeLabels = listOf(
                        stringResource(Res.string.player_decode_hard),
                        stringResource(Res.string.player_decode_soft),
                    )
                    SettingsOptionMenuRow(
                        title = stringResource(Res.string.settings_play_decode),
                        leadingIconRes = Res.drawable.ic_play_decode,
                        valueText = when (codec) {
                            DecodeSoft -> decodeLabels[1]
                            DecodeHard -> decodeLabels[0]
                            else -> codec
                        },
                        enabled = PlaySettingsPlatform.decodeOptionsEnabled(currentPlayType),
                        options = decodeLabels,
                        selectedIndex = if (codec == DecodeSoft) 1 else 0,
                        onSelect = { idx -> PlaybackSettingsState.exoDecode = if (idx == 1) DecodeSoft else DecodeHard },
                    )
                }
                }
                SettingsCard(if (mobile) SettingsCardPosition.MIDDLE else SettingsCardPosition.FIRST) {
                    val tiers = Anime4kTier.entries
                    val labels = tiers.map { stringResource(it.label) }
                    val selected = tiers.indexOfFirst { it.name == config.anime4kTier }.coerceAtLeast(0)
                    SettingsOptionMenuRow(
                        title = stringResource(Res.string.settings_play_anime4k),
                        leadingIconRes = Res.drawable.ic_play_anime4k,
                        valueText = labels[selected],
                        enabled = PlaySettingsPlatform.decodeOptionsEnabled(currentPlayType),
                        options = labels,
                        selectedIndex = selected,
                        onSelect = { idx -> PlaybackSettingsState.anime4kTier = tiers[idx].name },
                    )
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    val modes = Anime4kMode.entries
                    val labels = modes.map { stringResource(it.label) }
                    val selected = modes.indexOfFirst { it.name == config.anime4kMode }.coerceAtLeast(0)
                    SettingsOptionMenuRow(
                        title = stringResource(Res.string.settings_play_anime4k_mode),
                        leadingIconRes = Res.drawable.ic_play_anime4k,
                        valueText = labels[selected],
                        enabled = PlaySettingsPlatform.decodeOptionsEnabled(currentPlayType),
                        options = labels,
                        selectedIndex = selected,
                        onSelect = { idx -> PlaybackSettingsState.anime4kMode = modes[idx].name },
                    )
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    SettingsSwitchRow(
                        title = stringResource(Res.string.settings_play_anime4k_auto),
                        leadingIconRes = Res.drawable.ic_brightness_auto,
                        checked = config.anime4kAuto,
                        enabled = PlaySettingsPlatform.decodeOptionsEnabled(currentPlayType),
                        onCheckedChange = { PlaybackSettingsState.anime4kAuto = it },
                    )
                }
                SettingsCard(SettingsCardPosition.LAST) {
                    val widthIndex = Anime4kAutoWidths
                        .indexOf(config.anime4kAutoMaxWidth)
                        .coerceAtLeast(0)
                    SettingsOptionMenuRow(
                        title = stringResource(Res.string.settings_play_anime4k_auto_threshold),
                        leadingIconRes = Res.drawable.ic_cache_size,
                        valueText = autoWidthLabel(config.anime4kAutoMaxWidth),
                        enabled = PlaySettingsPlatform.decodeOptionsEnabled(currentPlayType) && config.anime4kAuto,
                        options = Anime4kAutoWidths.map { autoWidthLabel(it) },
                        selectedIndex = widthIndex,
                        onSelect = { idx -> PlaybackSettingsState.anime4kAutoMaxWidth = Anime4kAutoWidths[idx] },
                    )
                }
            }

            Spacer(Modifier.height(28.dp))

            SettingsGroup(title = stringResource(Res.string.settings_group_play_behavior)) {
                if (mobile) {
                SettingsCard(SettingsCardPosition.FIRST) {
                    SettingsSwitchRow(
                        title = stringResource(Res.string.settings_play_kernel_prewarm),
                        leadingIconRes = Res.drawable.ic_play_prewarm,
                        subtitle = stringResource(Res.string.settings_play_kernel_prewarm_subtitle),
                        checked = config.kernelPrewarm,
                        onCheckedChange = { checked ->
                            if (checked) {
                                showPrewarmWarning = true
                            } else {
                                PlaybackSettingsState.kernelPrewarm = false
                                platform.onKernelPrewarmChanged(false)
                            }
                        },
                    )
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    SettingsSwitchRow(
                        title = stringResource(Res.string.settings_play_tunnel),
                        leadingIconRes = Res.drawable.ic_play_tunnel,
                        checked = config.playTunnel,
                        onCheckedChange = { checked ->
                            if (checked && config.playRender != 1) PlaybackSettingsState.playRender = 1
                            PlaybackSettingsState.playTunnel = checked
                        },
                    )
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    SettingsSwitchRow(
                        title = stringResource(Res.string.settings_play_prefer_aac),
                        leadingIconRes = Res.drawable.ic_play_aac,
                        checked = config.preferAac,
                        onCheckedChange = { PlaybackSettingsState.preferAac = it },
                    )
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    SettingsSwitchRow(
                        title = stringResource(Res.string.settings_play_double_tap_seek),
                        subtitle = stringResource(Res.string.settings_play_double_tap_seek_subtitle),
                        checked = config.doubleTapSeek,
                        onCheckedChange = { PlaybackSettingsState.doubleTapSeek = it },
                    )
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    SettingsSwitchRow(
                        title = stringResource(Res.string.settings_play_long_press_speed_adjust),
                        subtitle = stringResource(Res.string.settings_play_long_press_speed_adjust_subtitle),
                        checked = config.longPressSpeedAdjust,
                        onCheckedChange = { PlaybackSettingsState.longPressSpeedAdjust = it },
                    )
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    SettingsSwitchRow(
                        title = stringResource(Res.string.settings_play_mini_progress),
                        subtitle = stringResource(Res.string.settings_play_mini_progress_subtitle),
                        checked = config.miniProgress,
                        onCheckedChange = { PlaybackSettingsState.miniProgress = it },
                    )
                }
                }
                SettingsCard(if (mobile) SettingsCardPosition.MIDDLE else SettingsCardPosition.FIRST) {
                    SettingsSwitchRow(
                        title = stringResource(Res.string.settings_play_introdb),
                        subtitle = stringResource(Res.string.settings_play_introdb_subtitle),
                        checked = config.introDbEnabled,
                        onCheckedChange = { PlaybackSettingsState.introDbEnabled = it },
                    )
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    SettingsSwitchRow(
                        title = stringResource(Res.string.settings_play_introdb_countdown),
                        subtitle = stringResource(Res.string.settings_play_introdb_countdown_subtitle),
                        checked = config.introSkipCountdown,
                        onCheckedChange = { PlaybackSettingsState.introSkipCountdown = it },
                    )
                }
                SettingsCard(SettingsCardPosition.LAST) {
                    SettingsSwitchRow(
                        title = stringResource(Res.string.settings_music_page),
                        leadingIconRes = Res.drawable.ic_music_page,
                        subtitle = stringResource(Res.string.settings_music_page_subtitle),
                        checked = UiSettingsState.config.musicAutoOpenPage,
                        onCheckedChange = { UiSettingsState.musicAutoOpenPage = it },
                    )
                }
            }

            if (mobile) {
            Spacer(Modifier.height(28.dp))

            SettingsGroup(title = stringResource(Res.string.settings_group_preload_cache)) {
                SettingsCard(SettingsCardPosition.FIRST) {
                    SettingsSwitchRow(
                        title = stringResource(Res.string.preload_next_episode),
                        leadingIconRes = Res.drawable.ic_preload_next,
                        subtitle = stringResource(Res.string.preload_next_episode_subtitle),
                        checked = config.preloadNextEpisode,
                        onCheckedChange = { PlaybackSettingsState.preloadNextEpisode = it },
                    )
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    SettingsSliderRow(
                        title = stringResource(Res.string.preload_duration),
                        leadingIconRes = Res.drawable.ic_preload_duration,
                        value = sliderPreloadDuration.toFloat(),
                        valueText = "${sliderPreloadDuration}s",
                        valueRange = 20f..120f,
                        steps = 9,
                        onValueChange = { sliderPreloadDuration = ((it - 20) / 10).roundToInt() * 10 + 20 },
                        onValueChangeFinished = {
                            if (sliderPreloadDuration != config.preloadDuration) {
                                PlaybackSettingsState.preloadDuration = sliderPreloadDuration
                            }
                        },
                    )
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    SettingsSwitchRow(
                        title = stringResource(Res.string.preload_play_cache),
                        leadingIconRes = Res.drawable.ic_play_cache,
                        subtitle = stringResource(Res.string.preload_play_cache_subtitle),
                        checked = config.playCache,
                        onCheckedChange = { PlaybackSettingsState.playCache = it },
                    )
                }
                SettingsCard(SettingsCardPosition.LAST) {
                    SettingsSliderRow(
                        title = stringResource(Res.string.preload_cache_size),
                        leadingIconRes = Res.drawable.ic_cache_size,
                        value = sliderCacheSize.toFloat(),
                        valueText = if (sliderCacheSize >= 1024) {
                            "%.1fGB".format(sliderCacheSize / 1024f)
                        } else {
                            "${sliderCacheSize}MB"
                        },
                        valueRange = 128f..4096f,
                        steps = 30,
                        onValueChange = { sliderCacheSize = ((it - 128) / 128).roundToInt() * 128 + 128 },
                        onValueChangeFinished = {
                            if (sliderCacheSize != config.exoCacheSizeMb) {
                                PlaybackSettingsState.exoCacheSizeMb = sliderCacheSize
                            }
                        },
                    )
                }
            }
            }

            Spacer(Modifier.height(28.dp))

            val idmInstalled = platform.externalDownloaderInstalled
            var downloadConcurrency by remember { mutableStateOf(DownloadSettings.concurrency) }
            var downloadMethod by remember { mutableStateOf(DownloadSettings.method) }
            var downloadWifiOnly by remember { mutableStateOf(DownloadSettings.wifiOnly) }
            var downloadAutoResume by remember { mutableStateOf(DownloadSettings.autoResume) }
            var downloadNotify by remember { mutableStateOf(DownloadSettings.notifyCompleted) }
            SettingsGroup(title = stringResource(Res.string.settings_group_download)) {
                SettingsCard(SettingsCardPosition.FIRST) {
                    SettingsOptionMenuRow(
                        title = stringResource(Res.string.settings_download_concurrency),
                        leadingIconRes = Res.drawable.ic_download,
                        valueText = downloadConcurrency.toString(),
                        options = listOf("1", "2", "3"),
                        selectedIndex = downloadConcurrency - 1,
                        onSelect = { idx ->
                            downloadConcurrency = idx + 1
                            DownloadSettings.concurrency = downloadConcurrency
                        },
                    )
                }
                if (mobile) {
                    // 桌面下载引擎还没接分段并行，先只在手机端展示这一项。
                    SettingsCard(SettingsCardPosition.MIDDLE) {
                        val threadOptions = listOf(1, 2, 3, 4, 6, 8)
                        var downloadThreads by remember { mutableStateOf(DownloadSettings.threads) }
                        SettingsOptionMenuRow(
                            title = stringResource(Res.string.settings_download_threads),
                            leadingIconRes = Res.drawable.ic_download,
                            valueText = downloadThreads.toString(),
                            options = threadOptions.map { it.toString() },
                            selectedIndex = threadOptions.indexOfFirst { it >= downloadThreads }
                                .coerceAtLeast(0),
                        onSelect = { idx ->
                            downloadThreads = threadOptions[idx]
                            DownloadSettings.threads = downloadThreads
                        },
                    )
                    }
                    SettingsCard(SettingsCardPosition.MIDDLE) {
                        var downloadSubfolder by remember { mutableStateOf(DownloadSettings.subfolder) }
                        SettingsSwitchRow(
                            title = stringResource(Res.string.settings_download_subfolder),
                            leadingIconRes = Res.drawable.ic_download,
                            subtitle = stringResource(Res.string.settings_download_subfolder_subtitle),
                            checked = downloadSubfolder,
                            onCheckedChange = {
                                downloadSubfolder = it
                                DownloadSettings.subfolder = it
                            },
                        )
                    }
                }
                if (mobile) {
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    SettingsSwitchRow(
                        title = stringResource(Res.string.settings_download_wifi_only),
                        leadingIconRes = Res.drawable.ic_download,
                        checked = downloadWifiOnly,
                        onCheckedChange = {
                            downloadWifiOnly = it
                            DownloadSettings.wifiOnly = it
                        },
                    )
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    // 没装 IDM+ 就不显示这一项，免得选了一个用不了的方式。
                    val shownMethod = if (!idmInstalled && downloadMethod == DownloadSettings.METHOD_IDM) {
                        DownloadSettings.METHOD_BUILTIN
                    } else {
                        downloadMethod
                    }
                    SettingsOptionMenuRow(
                        title = stringResource(Res.string.settings_download_method),
                        leadingIconRes = Res.drawable.ic_download,
                        valueText = stringResource(downloadMethodLabelRes(shownMethod)),
                        options = buildList {
                            add(stringResource(Res.string.download_method_ask))
                            add(stringResource(Res.string.download_method_builtin))
                            if (idmInstalled) add(stringResource(Res.string.download_method_idm))
                        },
                        selectedIndex = shownMethod,
                        onSelect = { idx ->
                            downloadMethod = idx
                            DownloadSettings.method = idx
                        },
                    )
                }
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    SettingsSwitchRow(
                        title = stringResource(Res.string.settings_download_auto_resume),
                        leadingIconRes = Res.drawable.ic_download,
                        checked = downloadAutoResume,
                        onCheckedChange = {
                            downloadAutoResume = it
                            DownloadSettings.autoResume = it
                        },
                    )
                }
                SettingsCard(SettingsCardPosition.LAST) {
                    SettingsSwitchRow(
                        title = stringResource(Res.string.settings_download_notify),
                        leadingIconRes = Res.drawable.ic_download,
                        checked = downloadNotify,
                        onCheckedChange = {
                            downloadNotify = it
                            DownloadSettings.notifyCompleted = it
                        },
                    )
                }
            }

            Spacer(Modifier.height(64.dp))
        }
    }

    if (showPrewarmWarning) {
        AVBoxAlertDialog(
            onDismissRequest = { showPrewarmWarning = false },
            title = { Text(stringResource(Res.string.dialog_kernel_prewarm_title)) },
            text = { Text(stringResource(Res.string.dialog_kernel_prewarm_message)) },
            dismissButton = {
                val dismiss = LocalSheetDismiss.current
                TextButton(onClick = { dismiss() }) {
                    Text(stringResource(Res.string.dialog_kernel_prewarm_cancel))
                }
            },
            confirmButton = {
                val dismissThen = LocalSheetDismissThen.current
                TextButton(onClick = {
                    dismissThen {
                        PlaybackSettingsState.kernelPrewarm = true
                        platform.onKernelPrewarmChanged(true)
                        showPrewarmWarning = false
                    }
                }) {
                    Text(stringResource(Res.string.dialog_kernel_prewarm_confirm))
                }
            },
        )
    }
}

private fun renderName(renderType: Int): String = if (renderType == 1) "SurfaceView" else "TextureView"

private fun downloadMethodLabelRes(method: Int): StringResource = when (method) {
    DownloadSettings.METHOD_BUILTIN -> Res.string.download_method_builtin
    DownloadSettings.METHOD_IDM -> Res.string.download_method_idm
    else -> Res.string.download_method_ask
}
