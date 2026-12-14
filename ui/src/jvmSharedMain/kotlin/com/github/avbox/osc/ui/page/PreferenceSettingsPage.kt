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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.event.UiChange
import com.github.avbox.osc.event.UiEvents
import com.github.avbox.osc.player.state.PlaybackSettingsState
import com.github.avbox.osc.ui.components.AVBoxAlertDialog
import com.github.avbox.osc.ui.components.AppTopBarScaffold
import com.github.avbox.osc.ui.components.LocalSheetDismiss
import com.github.avbox.osc.ui.components.LocalSheetDismissThen
import com.github.avbox.osc.ui.components.SettingsCard
import com.github.avbox.osc.ui.components.SettingsCardPosition
import com.github.avbox.osc.ui.components.SettingsGroup
import com.github.avbox.osc.ui.components.SettingsOptionMenuRow
import com.github.avbox.osc.ui.components.SettingsRow
import com.github.avbox.osc.ui.components.SettingsSliderRow
import com.github.avbox.osc.ui.components.SettingsSwitchRow
import com.github.avbox.osc.ui.components.TopBarActionBox
import com.github.avbox.osc.ui.platform.DanmuSource
import com.github.avbox.osc.ui.platform.PlatformApp
import com.github.avbox.osc.ui.settings.UiSettingsState
import com.github.avbox.osc.util.AppLanguage
import com.github.avbox.osc.util.DanmuSettingsState
import com.github.avbox.osc.util.FollowReminderSettingsState
import com.github.avbox.osc.util.HomeSettings
import com.github.avbox.osc.util.JarRefreshPolicy
import com.github.avbox.osc.util.LanguageState
import com.github.avbox.osc.util.SearchSettingsState
import com.github.avbox.ui.resources.*
import kotlin.math.roundToInt
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** 平台覆盖「详情页播放」选项（桌面端用「新窗口 / 当前界面」替代「全屏 / 小窗」）。 */
data class DetailPlayUi(
    val labels: List<String>,
    val selectedIndex: Int,
    val onSelect: (Int) -> Unit,
)

@Composable
fun PreferenceSettingsScreen(
    onNavigateBack: () -> Unit,
    /** 平台覆盖的详情页播放选项；null 时沿用手机端「全屏 / 小窗」。 */
    detailPlayUi: DetailPlayUi? = null,
    /** 桌面端隐藏手机专属项（自动画中画、长按倍速滑块）；自动切线路、m3u8 净化、缓冲倍数在桌面已实现，照常显示。 */
    hideMobilePlaybackOptions: Boolean = false,
    /** 桌面端隐藏 spider 引擎更新策略（桌面 jar 加载不走 JarRefreshPolicy）。 */
    hideEngineRefreshOption: Boolean = false,
    /** 平台专属的补充设置（桌面端如托盘行为）；手机端不传。 */
    extraContent: (@Composable () -> Unit)? = null,
) {
    val uiConfig = UiSettingsState.config
    val playbackConfig = PlaybackSettingsState.config
    val danmuConfig = DanmuSettingsState.config
    val searchConfig = SearchSettingsState.config
    val continueWatchingEnabled by HomeSettings.continueWatchingFlow.collectAsState()
    val danmuLineApi = DanmuSource.lineApiUrl()
    val danmuApiStatusRes = when {
        danmuConfig.api.isNotBlank() -> Res.string.common_set
        danmuLineApi.isNotEmpty() -> Res.string.settings_danmu_api_line
        else -> Res.string.common_not_set
    }
    var sliderSpeed by remember(uiConfig.longPressSpeed) { mutableStateOf(uiConfig.longPressSpeed) }
    var sliderBuffer by remember(playbackConfig.bufferTimes) { mutableStateOf(playbackConfig.bufferTimes) }
    var sliderThreads by remember(searchConfig.searchThreads) { mutableStateOf(searchConfig.searchThreads) }
    var danmuApiDialog by remember { mutableStateOf(false) }

    val listState = rememberScrollState()
    AppTopBarScaffold(
        titleContent = {
            Text(
                text = stringResource(Res.string.settings_preference_title),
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

            SettingsGroup(title = stringResource(Res.string.settings_group_language_layout)) {
                SettingsCard(SettingsCardPosition.FIRST) {
                    LanguageRow()
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    CollectColumnsRow(
                        columns = uiConfig.collectColumns,
                        onSelect = { columns -> UiSettingsState.collectColumns = columns },
                    )
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    if (detailPlayUi != null) {
                        SettingsOptionMenuRow(
                            title = stringResource(Res.string.settings_detail_play),
                            leadingIconRes = Res.drawable.ic_pref_detail_play,
                            valueText = detailPlayUi.labels[detailPlayUi.selectedIndex],
                            options = detailPlayUi.labels,
                            selectedIndex = detailPlayUi.selectedIndex,
                            onSelect = detailPlayUi.onSelect,
                        )
                    } else {
                        val detailPlayLabels = listOf(
                            stringResource(Res.string.settings_detail_play_fullscreen),
                            stringResource(Res.string.settings_detail_play_inline),
                        )
                        SettingsOptionMenuRow(
                            title = stringResource(Res.string.settings_detail_play),
                            leadingIconRes = Res.drawable.ic_pref_detail_play,
                            valueText = detailPlayLabels[if (playbackConfig.detailPlayFullscreen) 0 else 1],
                            options = detailPlayLabels,
                            selectedIndex = if (playbackConfig.detailPlayFullscreen) 0 else 1,
                            onSelect = { idx -> PlaybackSettingsState.detailPlayFullscreen = idx == 0 },
                        )
                    }
                }
                SettingsCard(SettingsCardPosition.LAST) {
                    SettingsSwitchRow(
                        title = stringResource(Res.string.settings_continue_watching),
                        leadingIconRes = Res.drawable.ic_tab_history,
                        subtitle = stringResource(Res.string.settings_continue_watching_subtitle),
                        checked = continueWatchingEnabled,
                        onCheckedChange = { HomeSettings.continueWatchingEnabled = it },
                    )
                }
            }

            Spacer(Modifier.height(28.dp))

            SettingsGroup(title = stringResource(Res.string.settings_group_privacy)) {
                SettingsCard(SettingsCardPosition.FIRST) {
                    SettingsSwitchRow(
                        title = stringResource(Res.string.settings_history_merge),
                        leadingIconRes = Res.drawable.ic_pref_history_merge,
                        checked = searchConfig.historyMerge,
                        onCheckedChange = {
                            SearchSettingsState.historyMerge = it
                            UiEvents.post(UiChange.HistoryChanged)
                        },
                    )
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    SettingsSwitchRow(
                        title = stringResource(Res.string.settings_incognito),
                        leadingIconRes = Res.drawable.ic_pref_incognito,
                        checked = uiConfig.incognito,
                        onCheckedChange = {
                            UiSettingsState.incognito = it
                            UiEvents.post(UiChange.HistoryChanged)
                        },
                    )
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    SettingsSwitchRow(
                        title = stringResource(Res.string.settings_hide_status_bar),
                        leadingIconRes = Res.drawable.ic_pref_hide_status_bar,
                        subtitle = stringResource(Res.string.settings_hide_status_bar_subtitle),
                        checked = uiConfig.hideStatusBar,
                        onCheckedChange = { UiSettingsState.hideStatusBar = it },
                    )
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    SettingsSwitchRow(
                        title = stringResource(Res.string.settings_gesture_disable),
                        leadingIconRes = Res.drawable.ic_pref_gesture,
                        subtitle = stringResource(Res.string.settings_gesture_disable_subtitle),
                        checked = uiConfig.gestureControlDisabled,
                        onCheckedChange = { UiSettingsState.gestureControlDisabled = it },
                    )
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    SettingsSwitchRow(
                        title = stringResource(Res.string.settings_nav_animation_disable),
                        leadingIconRes = Res.drawable.ic_pref_nav_animation,
                        checked = uiConfig.navAnimationDisabled,
                        onCheckedChange = { UiSettingsState.navAnimationDisabled = it },
                    )
                }
                SettingsCard(SettingsCardPosition.LAST) {
                    SettingsSwitchRow(
                        title = stringResource(Res.string.settings_nav_live_hidden),
                        leadingIconRes = Res.drawable.ic_pref_nav_live_hidden,
                        checked = uiConfig.navLiveHidden,
                        onCheckedChange = { UiSettingsState.navLiveHidden = it },
                    )
                }
            }

            Spacer(Modifier.height(28.dp))

            SettingsGroup(title = stringResource(Res.string.settings_group_follow_reminder)) {
                SettingsCard(SettingsCardPosition.FIRST) {
                    SettingsSwitchRow(
                        title = stringResource(Res.string.settings_follow_align_tmdb),
                        subtitle = stringResource(Res.string.settings_follow_align_tmdb_desc),
                        leadingIconRes = Res.drawable.ic_tab_following,
                        checked = FollowReminderSettingsState.alignToTmdbAirDate,
                        onCheckedChange = { FollowReminderSettingsState.alignToTmdbAirDate = it },
                    )
                }
                SettingsCard(SettingsCardPosition.LAST) {
                    SettingsSwitchRow(
                        title = stringResource(Res.string.settings_follow_skip_caught_up),
                        subtitle = stringResource(Res.string.settings_follow_skip_caught_up_desc),
                        leadingIconRes = Res.drawable.ic_tab_following,
                        checked = FollowReminderSettingsState.skipCaughtUp,
                        onCheckedChange = { FollowReminderSettingsState.skipCaughtUp = it },
                    )
                }
            }

            Spacer(Modifier.height(28.dp))

            SettingsGroup(title = stringResource(Res.string.settings_group_play_search)) {
                val desktop = hideMobilePlaybackOptions
                SettingsCard(SettingsCardPosition.FIRST) {
                    SettingsSwitchRow(
                        title = stringResource(Res.string.settings_auto_switch_line),
                        leadingIconRes = Res.drawable.ic_pref_auto_switch_line,
                        checked = playbackConfig.autoSwitchLine,
                        onCheckedChange = { PlaybackSettingsState.autoSwitchLine = it },
                    )
                }
                if (!desktop) {
                    SettingsCard(SettingsCardPosition.MIDDLE) {
                        SettingsSwitchRow(
                            title = stringResource(Res.string.settings_picture_in_picture_auto),
                            leadingIconRes = Res.drawable.player_ic_pip,
                            checked = playbackConfig.pictureInPictureAuto,
                            onCheckedChange = { PlaybackSettingsState.pictureInPictureAuto = it },
                        )
                    }
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    SettingsSwitchRow(
                        title = stringResource(Res.string.settings_m3u8_purify),
                        leadingIconRes = Res.drawable.ic_pref_m3u8_purify,
                        checked = playbackConfig.m3u8Purify,
                        onCheckedChange = { PlaybackSettingsState.m3u8Purify = it },
                    )
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    SettingsSwitchRow(
                        title = stringResource(Res.string.settings_danmu_switch),
                        leadingIconRes = Res.drawable.ic_pref_danmu,
                        checked = danmuConfig.open,
                        onCheckedChange = { DanmuSettingsState.open = it },
                    )
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    SettingsSwitchRow(
                        title = stringResource(Res.string.settings_danmu_auto_search),
                        subtitle = stringResource(Res.string.settings_danmu_auto_search_desc),
                        leadingIconRes = Res.drawable.ic_pref_danmu,
                        checked = danmuConfig.autoSearch,
                        onCheckedChange = { DanmuSettingsState.autoSearch = it },
                    )
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    SettingsRow(
                        title = stringResource(Res.string.settings_danmu_api),
                        subtitle = stringResource(Res.string.settings_danmu_api_desc),
                        leadingIconRes = Res.drawable.ic_pref_danmu_api,
                        valueText = stringResource(danmuApiStatusRes),
                        onClick = { danmuApiDialog = true },
                    )
                }
                if (!desktop) {
                    SettingsCard(SettingsCardPosition.MIDDLE) {
                        SettingsSliderRow(
                            title = stringResource(Res.string.settings_long_press_speed),
                            leadingIconRes = Res.drawable.ic_pref_long_press_speed,
                            value = sliderSpeed.toFloat(),
                            valueText = "${sliderSpeed}x",
                            valueRange = 2f..10f,
                            steps = 7,
                            onValueChange = { sliderSpeed = (it - 2).roundToInt() + 2 },
                            onValueChangeFinished = {
                                if (sliderSpeed != uiConfig.longPressSpeed) {
                                    UiSettingsState.longPressSpeed = sliderSpeed
                                }
                            },
                        )
                    }
                }
                SettingsCard(SettingsCardPosition.MIDDLE) {
                    SettingsSliderRow(
                        title = stringResource(Res.string.settings_buffer_time),
                        leadingIconRes = Res.drawable.ic_pref_buffer_time,
                        value = sliderBuffer.toFloat(),
                        valueText = "${sliderBuffer}x",
                        valueRange = 1f..10f,
                        steps = 8,
                        onValueChange = { sliderBuffer = (it - 1).roundToInt() + 1 },
                        onValueChangeFinished = {
                            if (sliderBuffer != playbackConfig.bufferTimes) {
                                PlaybackSettingsState.bufferTimes = sliderBuffer
                            }
                        },
                    )
                }
                SettingsCard(SettingsCardPosition.LAST) {
                    SettingsSliderRow(
                        title = stringResource(Res.string.settings_search_threads),
                        leadingIconRes = Res.drawable.ic_pref_search_threads,
                        value = sliderThreads.toFloat(),
                        valueText = "$sliderThreads",
                        valueRange = 16f..64f,
                        steps = 2,
                        onValueChange = { sliderThreads = ((it - 16) / 16).roundToInt() * 16 + 16 },
                        onValueChangeFinished = {
                            if (sliderThreads != searchConfig.searchThreads) {
                                SearchSettingsState.searchThreads = sliderThreads
                            }
                        },
                    )
                }
            }

            extraContent?.invoke()

            if (!hideEngineRefreshOption) {
                Spacer(Modifier.height(28.dp))
                SettingsGroup(title = stringResource(Res.string.settings_group_engine)) {
                    SettingsCard(SettingsCardPosition.SINGLE) {
                        JarRefreshRow()
                    }
                }
            }

            Spacer(Modifier.height(64.dp))
        }
    }

    if (danmuApiDialog) {
        // 为空时跟随线路接口：预填当前生效地址供查看/编辑，未改动则保持"跟随线路"
        val followLine = danmuConfig.api.isBlank()
        val initialApi = if (followLine) danmuLineApi else danmuConfig.api
        TextEditDialog(
            title = stringResource(Res.string.settings_danmu_api),
            initialText = initialApi,
            onDismiss = { danmuApiDialog = false },
            onConfirm = { text ->
                DanmuSettingsState.api = if (followLine && text == initialApi) "" else text
                danmuApiDialog = false
            },
        )
    }
}

@Composable
private fun CollectColumnsRow(columns: Int, onSelect: (Int) -> Unit) {
    val options = listOf(
        stringResource(Res.string.settings_collect_columns_three),
        stringResource(Res.string.settings_collect_columns_two),
    )
    val selectedIndex = if (columns == 3) 0 else 1
    SettingsOptionMenuRow(
        title = stringResource(Res.string.settings_collect_columns),
        leadingIconRes = Res.drawable.ic_pref_collect_columns,
        valueText = options[selectedIndex],
        options = options,
        selectedIndex = selectedIndex,
        onSelect = { idx -> onSelect(if (idx == 0) 3 else 2) },
    )
}

@Composable
private fun LanguageRow() {
    val available = LanguageState.available()
    val current = LanguageState.current()
    var pending by remember { mutableStateOf<AppLanguage?>(null) }
    var rollback by remember { mutableStateOf(AppLanguage.System) }
    var restarting by remember { mutableStateOf(false) }
    SettingsOptionMenuRow(
        title = stringResource(Res.string.settings_language),
        leadingIconRes = Res.drawable.ic_pref_language,
        valueText = stringResource(languageLabelRes(current)),
        options = available.map { stringResource(languageLabelRes(it)) },
        selectedIndex = available.indexOf(current),
        onSelect = { idx ->
            val target = available.getOrNull(idx)
            if (target != null && target != current) {
                rollback = current
                LanguageState.set(target)
                pending = target
            }
        },
    )
    val cancel = {
        LanguageState.set(rollback)
        pending = null
    }
    pending?.let {
        AVBoxAlertDialog(
            onDismissRequest = cancel,
            text = { Text(stringResource(Res.string.settings_language_restart_message)) },
            dismissButton = {
                val dismissAnimated = LocalSheetDismiss.current
                TextButton(onClick = { dismissAnimated() }) { Text(stringResource(Res.string.common_cancel)) }
            },
            confirmButton = {
                val dismissThen = LocalSheetDismissThen.current
                TextButton(onClick = {
                    dismissThen {
                        pending = null
                        restarting = true
                    }
                }) { Text(stringResource(Res.string.common_confirm)) }
            },
        )
    }
    if (restarting) {
        LaunchedEffect(Unit) {
            // 等两帧：让上面选中的语言落到 KV、并让弹层的退出动画走完，再交给平台重启。
            withFrameNanos { }
            withFrameNanos { }
            PlatformApp.restart()
        }
    }
}

private fun languageLabelRes(lang: AppLanguage): StringResource = when (lang) {
    AppLanguage.System -> Res.string.settings_language_system
    AppLanguage.SimplifiedChinese -> Res.string.settings_language_zh_hans
    AppLanguage.English -> Res.string.settings_language_en
    AppLanguage.TraditionalTW -> Res.string.settings_language_zh_hant_tw
    AppLanguage.TraditionalHK -> Res.string.settings_language_zh_hant_hk
}

/**
 * spider 引擎（spider.jar）自动重新下载策略。
 * 顺序必须与 [JarRefreshPolicy.ALL] 一致：每次启动 / 6h / 12h / 不自动下载。
 * 选择立即写 KV，下次 [com.github.avbox.osc.api.SpiderLoader] 加载 jar 时生效；
 * 「配置管理 → 更新引擎」手动按钮与「清除缓存」不受此策略限制。
 */
@Composable
private fun JarRefreshRow() {
    val options = listOf(
        stringResource(Res.string.settings_jar_refresh_always),
        stringResource(Res.string.settings_jar_refresh_6h),
        stringResource(Res.string.settings_jar_refresh_12h),
        stringResource(Res.string.settings_jar_refresh_never),
    )
    var selected by remember { mutableStateOf(JarRefreshPolicy.indexOf(JarRefreshPolicy.current())) }
    SettingsOptionMenuRow(
        title = stringResource(Res.string.settings_jar_refresh),
        subtitle = stringResource(Res.string.settings_jar_refresh_desc),
        leadingIconRes = Res.drawable.ic_settings_sync,
        valueText = options[selected],
        options = options,
        selectedIndex = selected,
        onSelect = { index ->
            selected = index
            JarRefreshPolicy.set(JarRefreshPolicy.ALL[index])
        },
    )
}
