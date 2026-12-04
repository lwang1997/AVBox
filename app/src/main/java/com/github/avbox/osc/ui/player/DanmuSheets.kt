package com.github.avbox.osc.ui.player

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.R
import com.github.avbox.osc.api.DanmakuApi
import com.github.avbox.osc.bean.DanmuSearchResult
import com.github.avbox.osc.player.state.DanmuSearchSheetState
import com.github.avbox.osc.player.state.DanmuSettingSheetState
import com.github.avbox.osc.util.DanmuSettingsState
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import com.github.avbox.ui.resources.*
import org.jetbrains.compose.resources.stringResource

private val DANMU_SPEEDS = listOf(2.4f, 1.8f, 1.5f, 1.0f)

/** 弹幕时间轴上限（秒）。 */
private const val DANMU_TIME_OFFSET_MAX = 300

@Composable
fun DanmuSettingSheet(sheet: DanmuSettingSheetState, onDismiss: () -> Unit) {
    PlayerDialog(onDismiss = onDismiss) {
        val dismissThen = LocalPlayerSheetDismissThen.current
        SheetPanel(width = playerDim(520f), scrollable = true) {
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
            val postSettings: (Boolean) -> Unit = { forColor ->
                sheet.onSettingsApplied(forColor)
            }
            val applyTimeOffset: () -> Unit = {
                DanmuSettingsState.timeOffsetSeconds = timeOffset
                postSettings(false)
            }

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
                    })
            }
            SheetLabelRow(stringResource(Res.string.danmu_online)) {
                SheetButton(
                    text = stringResource(Res.string.common_search),
                    onClick = {
                        dismissThen { sheet.onOpenSearch() }
                    },
                    modifier = Modifier.weight(1f),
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
                            autoSearchIdx = if (enabled) 0 else 1
                            DanmuSettingsState.autoSearch = enabled
                            if (enabled && !wasEnabled) sheet.onAutoSearchEnabled()
                        })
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
                        postSettings(true)
                    })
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
                        postSettings(false)
                    })
                }
                SheetLabelRow(stringResource(Res.string.danmu_size)) {
                    SheetStepper(
                        stringResource(Res.string.danmu_size_value, size),
                        onMinus = {
                            if (size > 6) {
                                size--
                                DanmuSettingsState.sizeScale = size / 10f
                                postSettings(false)
                            }
                        },
                        onPlus = {
                            if (size < 20) {
                                size++
                                DanmuSettingsState.sizeScale = size / 10f
                                postSettings(false)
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
                                postSettings(false)
                            }
                        },
                        onPlus = {
                            if (line < 15) {
                                line++
                                DanmuSettingsState.maxLine = line
                                postSettings(false)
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
                                postSettings(false)
                            }
                        },
                        onPlus = {
                            if (alpha < 100) {
                                alpha += 10
                                DanmuSettingsState.alpha = alpha / 100f
                                postSettings(false)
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
                        )
                        Spacer(Modifier.weight(1f))
                        Text(
                            text = stringResource(
                                R.string.danmu_time_offset_value,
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
                                    applyTimeOffset()
                                }
                            },
                            modifier = Modifier.size(playerDim(50f)),
                        )
                        Spacer(Modifier.width(playerDim(10f)))
                        SheetButton(
                            text = "+1",
                            onClick = {
                                if (timeOffset < DANMU_TIME_OFFSET_MAX) {
                                    timeOffset++
                                    applyTimeOffset()
                                }
                            },
                            modifier = Modifier.size(playerDim(50f)),
                        )
                    }
                    Slider(
                        value = timeOffset.toFloat(),
                        onValueChange = { timeOffset = it.roundToInt() },
                        onValueChangeFinished = { applyTimeOffset() },
                        valueRange = -DANMU_TIME_OFFSET_MAX.toFloat()..DANMU_TIME_OFFSET_MAX.toFloat(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Spacer(Modifier.height(playerDim(12f)))
        }
    }
}

@Composable
fun DanmuSearchSheet(sheet: DanmuSearchSheetState, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var word by remember { mutableStateOf(sheet.searchWord) }
    var results by remember { mutableStateOf(emptyList<DanmuSearchResult>()) }
    var loading by remember { mutableStateOf(false) }

    val search: (String) -> Unit = { raw ->
        val w = raw.trim()
        if (w.isEmpty()) {
            Toast.makeText(context, context.getString(R.string.toast_input_empty), Toast.LENGTH_SHORT).show()
        } else {
            loading = true
            results = emptyList()
            scope.launch {
                val list = try {
                    DanmakuApi.searchList(w, sheet.episode)
                } catch (e: DanmakuApi.DanmakuException) {
                    loading = false
                    results = emptyList()
                    Toast.makeText(context, e.message ?: "", Toast.LENGTH_SHORT).show()
                    return@launch
                }
                loading = false
                results = list
                if (list.isEmpty()) {
                    Toast.makeText(context, context.getString(R.string.toast_danmu_not_found), Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        if (sheet.searchWord.isNotBlank()) search(sheet.searchWord)
    }
    DisposableEffect(Unit) {
        onDispose { DanmakuApi.cancel() }
    }

    PlayerDialog(onDismiss = onDismiss) {
        val dismiss = LocalPlayerSheetDismiss.current
        SheetPanel(
                width = playerDim(960f),
                modifier = Modifier.height(playerDim(480f)),
            ) {
                Spacer(Modifier.height(playerDim(30f)))
                Row(
                    Modifier
                        .padding(horizontal = playerDim(30f))
                        .height(playerDim(50f)),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SheetInput(
                        value = word,
                        onValueChange = { word = it },
                        hint = stringResource(Res.string.danmu_search_hint),
                        modifier = Modifier.weight(1f),
                        onSubmit = { search(word) },
                    )
                    Spacer(Modifier.width(playerDim(10f)))
                    SheetButton(
                        text = stringResource(Res.string.common_search),
                        onClick = { search(word) },
                        contentPadding = playerDim(20f),
                    )
                }
                Spacer(Modifier.height(playerDim(10f)))
                Box(
                    Modifier
                        .weight(1f)
                        .padding(horizontal = playerDim(30f)),
                ) {
                    when {
                        loading -> SheetLoading(size = playerDim(50f))
                        results.isEmpty() -> Text(
                            text = stringResource(Res.string.danmu_search_empty),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = playerTextSize(20f),
                            modifier = Modifier.align(Alignment.Center),
                        )
                        else -> LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(playerDim(5f)),
                        ) {
                            itemsIndexed(results) { _, item ->
                                SheetListRow(text = item.name, onClick = {
                                    loading = true
                                    scope.launch {
                                        val danmu = try {
                                            DanmakuApi.loadSearchResult(item)
                                        } catch (e: DanmakuApi.DanmakuException) {
                                            loading = false
                                            Toast.makeText(context, e.message ?: "", Toast.LENGTH_SHORT).show()
                                            return@launch
                                        }
                                        dismiss()
                                        sheet.onLoad(danmu)
                                    }
                                })
                            }
                        }
                    }
                }
                Spacer(Modifier.height(playerDim(30f)))
            }
    }
}
