package com.github.avbox.desktop.page

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.player.state.DanmuSettingSheetState
import com.github.avbox.osc.ui.player.PlayerDialog
import com.github.avbox.osc.ui.player.SheetButton
import com.github.avbox.osc.ui.player.SheetChipRow
import com.github.avbox.osc.ui.player.SheetHeaderRow
import com.github.avbox.osc.ui.player.SheetLabelRow
import com.github.avbox.osc.ui.player.SheetPanel
import com.github.avbox.osc.ui.player.SheetStepper
import com.github.avbox.osc.ui.player.SheetTextAction
import com.github.avbox.osc.ui.player.playerDim
import com.github.avbox.osc.ui.player.playerTextSize
import com.github.avbox.osc.util.DanmuSettingsState
import com.github.avbox.ui.resources.Res
import com.github.avbox.ui.resources.common_default
import com.github.avbox.ui.resources.common_off
import com.github.avbox.ui.resources.common_on
import com.github.avbox.ui.resources.danmu_alpha
import com.github.avbox.ui.resources.danmu_auto_search
import com.github.avbox.ui.resources.danmu_color
import com.github.avbox.ui.resources.danmu_color_random
import com.github.avbox.ui.resources.common_search
import com.github.avbox.ui.resources.danmu_lines
import com.github.avbox.ui.resources.danmu_lines_value
import com.github.avbox.ui.resources.danmu_online
import com.github.avbox.ui.resources.danmu_settings
import com.github.avbox.ui.resources.danmu_size
import com.github.avbox.ui.resources.danmu_size_value
import com.github.avbox.ui.resources.danmu_speed
import com.github.avbox.ui.resources.danmu_speed_fast
import com.github.avbox.ui.resources.danmu_speed_normal
import com.github.avbox.ui.resources.danmu_speed_slow
import com.github.avbox.ui.resources.danmu_speed_very_slow
import com.github.avbox.ui.resources.danmu_time_offset
import com.github.avbox.ui.resources.danmu_time_offset_value
import com.github.avbox.ui.resources.settings_danmu_switch
import com.github.avbox.ui.resources.theme_reset
import kotlin.math.roundToInt
import org.jetbrains.compose.resources.stringResource

/** 与手机端 DanmuSheets 相同的四档速度。 */
private val DANMU_SPEEDS = listOf(2.4f, 1.8f, 1.5f, 1.0f)

private const val DANMU_TIME_OFFSET_MAX = 300

/**
 * 桌面播放器弹幕设置面板：开关 / 自动搜索 / 颜色 / 速度 / 字号 / 行数 / 透明度 / 时间轴。
 *
 * 所有设置都落在共享的 [DanmuSettingsState]，弹幕层实时读取，滑块与胶囊改动立即生效；
 * 只有「自动搜索」和「重新加载」会影响本集弹幕数据，需要重新解析。
 */
@Composable
fun DesktopDanmuSheet(
    sheet: DanmuSettingSheetState,
    itemCount: Int,
    onReload: () -> Unit,
    panelWidth: Dp,
    onDismiss: () -> Unit,
) {
    PlayerDialog(onDismiss = onDismiss) {
        SheetPanel(width = panelWidth, scrollable = true) {
            var colorIdx by remember { mutableIntStateOf(if (DanmuSettingsState.config.randomColor) 1 else 0) }
            var speedIdx by remember {
                mutableIntStateOf(DANMU_SPEEDS.indexOf(DanmuSettingsState.config.speed).coerceAtLeast(0))
            }
            var size by remember { mutableIntStateOf(Math.round(DanmuSettingsState.config.sizeScale * 10)) }
            var line by remember { mutableIntStateOf(DanmuSettingsState.config.maxLine) }
            var alpha by remember { mutableIntStateOf(Math.round(DanmuSettingsState.config.alpha * 100)) }
            var autoSearchIdx by remember {
                mutableIntStateOf(if (DanmuSettingsState.config.autoSearch) 0 else 1)
            }
            var shownIdx by remember { mutableIntStateOf(if (sheet.danmuShown) 0 else 1) }
            var timeOffset by remember { mutableIntStateOf(DanmuSettingsState.config.timeOffsetSeconds) }

            Spacer(Modifier.height(playerDim(24f)))
            SheetHeaderRow(title = stringResource(Res.string.danmu_settings)) {
                SheetTextAction(
                    text = stringResource(Res.string.theme_reset),
                    padding = 0.dp,
                    fontSizeMm = 22f,
                    onClick = {
                        sheet.onReset()
                        colorIdx = if (DanmuSettingsState.config.randomColor) 1 else 0
                        speedIdx = DANMU_SPEEDS.indexOf(DanmuSettingsState.config.speed).coerceAtLeast(0)
                        size = Math.round(DanmuSettingsState.config.sizeScale * 10)
                        line = DanmuSettingsState.config.maxLine
                        alpha = Math.round(DanmuSettingsState.config.alpha * 100)
                        autoSearchIdx = if (DanmuSettingsState.config.autoSearch) 0 else 1
                        shownIdx = if (DanmuSettingsState.config.open) 0 else 1
                        timeOffset = DanmuSettingsState.config.timeOffsetSeconds
                    },
                )
            }
            Spacer(Modifier.height(playerDim(12f)))

            SheetLabelRow(stringResource(Res.string.settings_danmu_switch)) {
                SheetChipRow(
                    listOf(
                        stringResource(Res.string.common_on),
                        stringResource(Res.string.common_off),
                    ),
                    shownIdx,
                    onSelect = { idx ->
                        shownIdx = idx
                        sheet.onShownChange(idx == 0)
                    },
                )
            }
            SheetLabelRow(stringResource(Res.string.danmu_auto_search)) {
                SheetChipRow(
                    listOf(
                        stringResource(Res.string.common_on),
                        stringResource(Res.string.common_off),
                    ),
                    autoSearchIdx,
                    onSelect = { idx ->
                        val enabled = idx == 0
                        val wasEnabled = autoSearchIdx == 0
                        autoSearchIdx = idx
                        DanmuSettingsState.autoSearch = enabled
                        if (enabled && !wasEnabled) sheet.onAutoSearchEnabled()
                    },
                )
            }
            SheetLabelRow(stringResource(Res.string.danmu_online)) {
                SheetButton(
                    text = stringResource(Res.string.common_search),
                    onClick = { sheet.onOpenSearch() },
                    modifier = Modifier.weight(1f),
                )
            }
            SheetLabelRow(stringResource(Res.string.danmu_color)) {
                SheetChipRow(
                    listOf(
                        stringResource(Res.string.common_default),
                        stringResource(Res.string.danmu_color_random),
                    ),
                    colorIdx,
                    onSelect = { idx ->
                        colorIdx = idx
                        DanmuSettingsState.randomColor = idx == 1
                        sheet.onSettingsApplied(true)
                    },
                )
            }
            SheetLabelRow(stringResource(Res.string.danmu_speed)) {
                SheetChipRow(
                    listOf(
                        stringResource(Res.string.danmu_speed_very_slow),
                        stringResource(Res.string.danmu_speed_slow),
                        stringResource(Res.string.danmu_speed_normal),
                        stringResource(Res.string.danmu_speed_fast),
                    ),
                    speedIdx,
                    onSelect = { idx ->
                        speedIdx = idx
                        DanmuSettingsState.speed = DANMU_SPEEDS[idx]
                        sheet.onSettingsApplied(false)
                    },
                )
            }
            SheetLabelRow(stringResource(Res.string.danmu_size)) {
                SheetStepper(
                    stringResource(Res.string.danmu_size_value, size),
                    onMinus = {
                        if (size > 6) {
                            size--
                            DanmuSettingsState.sizeScale = size / 10f
                            sheet.onSettingsApplied(false)
                        }
                    },
                    onPlus = {
                        if (size < 20) {
                            size++
                            DanmuSettingsState.sizeScale = size / 10f
                            sheet.onSettingsApplied(false)
                        }
                    },
                )
            }
            SheetLabelRow(stringResource(Res.string.danmu_lines)) {
                SheetStepper(
                    stringResource(Res.string.danmu_lines_value, line),
                    onMinus = {
                        if (line > 1) {
                            line--
                            DanmuSettingsState.maxLine = line
                            sheet.onSettingsApplied(false)
                        }
                    },
                    onPlus = {
                        if (line < 15) {
                            line++
                            DanmuSettingsState.maxLine = line
                            sheet.onSettingsApplied(false)
                        }
                    },
                )
            }
            SheetLabelRow(stringResource(Res.string.danmu_alpha)) {
                SheetStepper(
                    "$alpha%",
                    onMinus = {
                        if (alpha > 10) {
                            alpha -= 10
                            DanmuSettingsState.alpha = alpha / 100f
                            sheet.onSettingsApplied(false)
                        }
                    },
                    onPlus = {
                        if (alpha < 100) {
                            alpha += 10
                            DanmuSettingsState.alpha = alpha / 100f
                            sheet.onSettingsApplied(false)
                        }
                    },
                )
            }
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = playerDim(30f), vertical = playerDim(5f)),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(Res.string.danmu_time_offset),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = playerTextSize(20f),
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = stringResource(
                            Res.string.danmu_time_offset_value,
                            if (timeOffset > 0) "+$timeOffset" else "$timeOffset",
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = playerTextSize(20f),
                        fontWeight = FontWeight.Medium,
                    )
                    Spacer(Modifier.width(playerDim(10f)))
                    SheetButton(
                        text = "-1",
                        onClick = {
                            if (timeOffset > -DANMU_TIME_OFFSET_MAX) {
                                timeOffset--
                                DanmuSettingsState.timeOffsetSeconds = timeOffset
                            }
                        },
                        modifier = Modifier.width(playerDim(50f)),
                    )
                    Spacer(Modifier.width(playerDim(10f)))
                    SheetButton(
                        text = "+1",
                        onClick = {
                            if (timeOffset < DANMU_TIME_OFFSET_MAX) {
                                timeOffset++
                                DanmuSettingsState.timeOffsetSeconds = timeOffset
                            }
                        },
                        modifier = Modifier.width(playerDim(50f)),
                    )
                }
                Slider(
                    value = timeOffset.toFloat(),
                    onValueChange = { timeOffset = it.roundToInt() },
                    onValueChangeFinished = { DanmuSettingsState.timeOffsetSeconds = timeOffset },
                    valueRange = -DANMU_TIME_OFFSET_MAX.toFloat()..DANMU_TIME_OFFSET_MAX.toFloat(),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            SheetLabelRow("本集弹幕") {
                Text(
                    text = "$itemCount 条",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = playerTextSize(20f),
                    fontWeight = FontWeight.Medium,
                )
                Spacer(Modifier.weight(1f))
                SheetButton(
                    text = "重新加载",
                    onClick = onReload,
                    modifier = Modifier.width(playerDim(120f)),
                )
            }
            Spacer(Modifier.height(playerDim(20f)))
        }
    }
}
