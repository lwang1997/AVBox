package com.github.avbox.osc.ui.page

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.ui.components.SettingsCard
import com.github.avbox.osc.ui.components.SettingsCardPosition
import com.github.avbox.osc.ui.components.SettingsGroup
import com.github.avbox.osc.ui.components.SettingsRow
import com.github.avbox.osc.ui.theme.cardContainer
import com.github.avbox.osc.util.SourceHealthSettingsState
import com.github.avbox.ui.resources.Res
import com.github.avbox.ui.resources.health_cancel
import com.github.avbox.ui.resources.health_classes
import com.github.avbox.ui.resources.health_copy_failed
import com.github.avbox.ui.resources.health_elapsed
import com.github.avbox.ui.resources.health_empty
import com.github.avbox.ui.resources.health_empty_hint
import com.github.avbox.ui.resources.health_export
import com.github.avbox.ui.resources.health_filter_all
import com.github.avbox.ui.resources.health_filter_fail
import com.github.avbox.ui.resources.health_filter_ok
import com.github.avbox.ui.resources.health_filter_skip
import com.github.avbox.ui.resources.health_filter_slow
import com.github.avbox.ui.resources.health_intro
import com.github.avbox.ui.resources.health_last_time
import com.github.avbox.ui.resources.health_no_match
import com.github.avbox.ui.resources.health_note_health
import com.github.avbox.ui.resources.health_paused_playing
import com.github.avbox.ui.resources.health_restart
import com.github.avbox.ui.resources.health_retest_failed
import com.github.avbox.ui.resources.health_running
import com.github.avbox.ui.resources.health_section_action
import com.github.avbox.ui.resources.health_section_intro
import com.github.avbox.ui.resources.health_section_params
import com.github.avbox.ui.resources.health_section_result
import com.github.avbox.ui.resources.health_section_summary
import com.github.avbox.ui.resources.health_sources_count
import com.github.avbox.ui.resources.health_spider_threads
import com.github.avbox.ui.resources.health_start
import com.github.avbox.ui.resources.health_status_skip
import com.github.avbox.ui.resources.health_summary_fail
import com.github.avbox.ui.resources.health_summary_ok
import com.github.avbox.ui.resources.health_summary_skip
import com.github.avbox.ui.resources.health_summary_slow
import com.github.avbox.ui.resources.health_summary_total
import com.github.avbox.ui.resources.health_threads
import com.github.avbox.ui.resources.health_timeout
import com.github.avbox.ui.resources.health_timeout_note
import com.github.avbox.ui.resources.health_title
import com.github.avbox.ui.resources.health_videos
import com.github.avbox.ui.resources.ic_arrow_down
import com.github.avbox.ui.resources.ic_arrow_up
import com.github.avbox.ui.resources.site_health_bad
import com.github.avbox.ui.resources.site_health_ok
import com.github.avbox.ui.resources.site_health_warn
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 源体检面板（手机与桌面共用）：只渲染 [SourceHealthUiState]，动作全部经 [SourceHealthActions]
 * 交回宿主，探测逻辑与平台能力（导出、剪贴板、Toast）都不在本文件。
 */
@Composable
fun SourceHealthScreen(
    state: SourceHealthUiState,
    actions: SourceHealthActions,
    modifier: Modifier = Modifier,
    bottomPadding: Dp = 0.dp,
) {
    var filter by remember { mutableStateOf<HealthStatus?>(null) }
    var expandedKey by remember { mutableStateOf<String?>(null) }
    val healthSettings = SourceHealthSettingsState
    var threads by remember { mutableStateOf(healthSettings.threads) }
    var spiderThreads by remember { mutableStateOf(healthSettings.spiderThreads) }
    var timeoutSeconds by remember { mutableStateOf(healthSettings.timeoutSeconds) }
    var paramsExpanded by rememberSaveable { mutableStateOf(false) }
    val visible = remember(state.rows, filter) {
        if (filter == null) state.rows else state.rows.filter { it.status == filter }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = 8.dp,
            bottom = bottomPadding + 24.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            SettingsGroup(title = stringResource(Res.string.health_section_intro)) {
                SettingsCard(position = SettingsCardPosition.FIRST) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        HealthHint(stringResource(Res.string.health_intro))
                        HealthHint(stringResource(Res.string.health_sources_count, state.available))
                        HealthHint(stringResource(Res.string.health_timeout_note))
                        HealthHint(stringResource(Res.string.health_note_health))
                    }
                }
                // 体检参数：默认只留一行摘要，点开才展开滑杆，别把概览/操作挤到第二屏
                SettingsCard(position = SettingsCardPosition.LAST) {
                    SettingsRow(
                        title = stringResource(Res.string.health_section_params),
                        valueText = "$threads · $spiderThreads · ${timeoutSeconds}s",
                        onClick = { paramsExpanded = !paramsExpanded },
                        showChevron = false,
                        trailing = {
                            Icon(
                                painter = painterResource(
                                    if (paramsExpanded) Res.drawable.ic_arrow_up else Res.drawable.ic_arrow_down,
                                ),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        },
                    )
                    if (paramsExpanded) {
                        CompactSliderRow(
                            title = stringResource(Res.string.health_threads),
                            value = threads,
                            valueRange = healthSettings.THREADS_MIN..healthSettings.THREADS_MAX,
                            step = healthSettings.THREADS_STEP,
                            onValueChange = { threads = it },
                            onValueChangeFinished = { healthSettings.threads = threads },
                        )
                        CompactSliderRow(
                            title = stringResource(Res.string.health_spider_threads),
                            value = spiderThreads,
                            valueRange = healthSettings.SPIDER_THREADS_MIN..healthSettings.SPIDER_THREADS_MAX,
                            step = healthSettings.SPIDER_THREADS_STEP,
                            onValueChange = { spiderThreads = it },
                            onValueChangeFinished = { healthSettings.spiderThreads = spiderThreads },
                        )
                        CompactSliderRow(
                            title = stringResource(Res.string.health_timeout),
                            value = timeoutSeconds,
                            valueSuffix = "s",
                            valueRange = healthSettings.TIMEOUT_MIN_S..healthSettings.TIMEOUT_MAX_S,
                            step = healthSettings.TIMEOUT_STEP_S,
                            onValueChange = { timeoutSeconds = it },
                            onValueChangeFinished = { healthSettings.timeoutSeconds = timeoutSeconds },
                        )
                    }
                }
            }
        }

        if (state.rows.isNotEmpty() || state.running) {
            item {
                SettingsGroup(title = stringResource(Res.string.health_section_summary)) {
                    SettingsCard(position = SettingsCardPosition.SINGLE) {
                        SummaryBody(state)
                    }
                }
            }
        }

        item {
            SettingsGroup(title = stringResource(Res.string.health_section_action)) {
                SettingsCard(position = SettingsCardPosition.SINGLE) {
                    ActionBody(
                        state = state,
                        actions = actions,
                    )
                }
            }
        }

        if (state.rows.isNotEmpty()) {
            item {
                FilterRow(
                    summary = state.summary,
                    selected = filter,
                    onSelect = { filter = it },
                )
            }
            if (visible.isEmpty()) {
                item {
                    Text(
                        text = stringResource(Res.string.health_no_match),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 12.dp),
                    )
                }
            } else {
                items(visible, key = { it.key }) { row ->
                    HealthRowCard(
                        row = row,
                        expanded = expandedKey == row.key,
                        onToggle = {
                            expandedKey = if (expandedKey == row.key) null else row.key
                        },
                    )
                }
            }
        } else if (!state.running) {
            item {
                SettingsGroup(title = stringResource(Res.string.health_section_result)) {
                    SettingsCard(position = SettingsCardPosition.SINGLE) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = stringResource(Res.string.health_empty),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = stringResource(Res.string.health_empty_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SummaryBody(state: SourceHealthUiState) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth()) {
            MetricCell(
                state.summary.total,
                Res.string.health_summary_total,
                MaterialTheme.colorScheme.onSurface,
                Modifier.weight(1f),
            )
            MetricCell(
                state.summary.ok,
                Res.string.health_summary_ok,
                MaterialTheme.colorScheme.primary,
                Modifier.weight(1f),
            )
            MetricCell(
                state.summary.slow,
                Res.string.health_summary_slow,
                MaterialTheme.colorScheme.tertiary,
                Modifier.weight(1f),
            )
            MetricCell(
                state.summary.fail,
                Res.string.health_summary_fail,
                MaterialTheme.colorScheme.error,
                Modifier.weight(1f),
            )
            MetricCell(
                state.summary.skip,
                Res.string.health_summary_skip,
                MaterialTheme.colorScheme.onSurfaceVariant,
                Modifier.weight(1f),
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            HealthHint(stringResource(Res.string.health_elapsed, formatDuration(state.summary.elapsedMs)))
            if (state.finishedAt > 0L) {
                HealthHint(stringResource(Res.string.health_last_time, clock(state.finishedAt)))
            }
        }
    }
}

@Composable
private fun MetricCell(value: Int, labelRes: StringResource, color: Color, modifier: Modifier) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = value.toString(),
            style = MaterialTheme.typography.titleLarge,
            color = color,
        )
        Text(
            text = stringResource(labelRes),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ActionBody(state: SourceHealthUiState, actions: SourceHealthActions) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = actions.onStart,
                enabled = !state.running && state.available > 0,
                modifier = Modifier.weight(1f),
            ) {
                Text(stringResource(if (state.rows.isEmpty()) Res.string.health_start else Res.string.health_restart))
            }
            if (state.running) {
                OutlinedButton(onClick = actions.onCancel, modifier = Modifier.weight(1f)) {
                    Text(stringResource(Res.string.health_cancel))
                }
            }
        }
        if (!state.running && state.summary.fail > 0) {
            OutlinedButton(
                onClick = actions.onRetestFailed,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(Res.string.health_retest_failed, state.summary.fail))
            }
        }
        if (state.running) {
            val fraction = if (state.total > 0) state.done.toFloat() / state.total else 0f
            LinearProgressIndicator(
                progress = { fraction.coerceIn(0f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(5.dp),
                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                drawStopIndicator = {},
            )
            val currentLabel = if (state.currentName.isBlank()) {
                stringResource(Res.string.health_title)
            } else {
                state.currentName
            }
            Text(
                text = if (state.paused) {
                    stringResource(Res.string.health_paused_playing)
                } else {
                    stringResource(
                        Res.string.health_running,
                        currentLabel,
                        state.done,
                        state.total,
                    )
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = actions.onExport, enabled = !state.running && state.rows.isNotEmpty()) {
                Text(stringResource(Res.string.health_export))
            }
            TextButton(
                onClick = actions.onCopyFailures,
                enabled = !state.running && state.summary.fail > 0,
            ) {
                Text(stringResource(Res.string.health_copy_failed))
            }
        }
    }
}

@Composable
private fun FilterRow(summary: HealthSummaryUi, selected: HealthStatus?, onSelect: (HealthStatus?) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FilterChip(
            selected = selected == null,
            onClick = { onSelect(null) },
            label = { Text(stringResource(Res.string.health_filter_all, summary.total)) },
        )
        FilterChip(
            selected = selected == HealthStatus.FAIL,
            onClick = { onSelect(HealthStatus.FAIL) },
            label = { Text(stringResource(Res.string.health_filter_fail, summary.fail)) },
        )
        FilterChip(
            selected = selected == HealthStatus.SLOW,
            onClick = { onSelect(HealthStatus.SLOW) },
            label = { Text(stringResource(Res.string.health_filter_slow, summary.slow)) },
        )
        FilterChip(
            selected = selected == HealthStatus.SKIP,
            onClick = { onSelect(HealthStatus.SKIP) },
            label = { Text(stringResource(Res.string.health_filter_skip, summary.skip)) },
        )
        FilterChip(
            selected = selected == HealthStatus.OK,
            onClick = { onSelect(HealthStatus.OK) },
            label = { Text(stringResource(Res.string.health_filter_ok, summary.ok)) },
        )
    }
}

@Composable
private fun HealthRowCard(row: HealthRowUi, expanded: Boolean, onToggle: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(HealthRowCorner),
        color = MaterialTheme.colorScheme.cardContainer,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle),
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusBadge(row.status)
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 10.dp),
                ) {
                    Text(
                        text = row.name,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        HealthHint(row.engine)
                        if (row.classes > 0) {
                            HealthHint(stringResource(Res.string.health_classes, row.classes))
                        }
                        if (row.videos > 0) {
                            HealthHint(stringResource(Res.string.health_videos, row.videos))
                        }
                    }
                }
                Text(
                    text = formatDuration(row.latencyMs),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (expanded && row.detail.isNotBlank()) {
                Text(
                    text = row.detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (row.status == HealthStatus.FAIL) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun StatusBadge(status: HealthStatus) {
    val label = when (status) {
        HealthStatus.OK -> stringResource(Res.string.site_health_ok)
        HealthStatus.SLOW -> stringResource(Res.string.site_health_warn)
        HealthStatus.FAIL -> stringResource(Res.string.site_health_bad)
        HealthStatus.SKIP -> stringResource(Res.string.health_status_skip)
    }
    val (background, foreground) = when (status) {
        HealthStatus.OK -> Color(0xFFE8F5E9) to OK_FG
        HealthStatus.SLOW -> Color(0xFFFFF8E1) to SLOW_FG
        HealthStatus.FAIL -> Color(0xFFFFEBEE) to FAIL_FG
        HealthStatus.SKIP -> MaterialTheme.colorScheme.surfaceContainerHighest to
            MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(shape = MaterialTheme.shapes.extraSmall, color = background) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = foreground,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun HealthHint(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

private fun formatDuration(ms: Long): String {
    if (ms <= 0L) return "-"
    return if (ms < 1000L) {
        "${ms}ms"
    } else {
        String.format(Locale.ROOT, "%.1fs", ms / 1000.0)
    }
}

private fun clock(timestamp: Long): String =
    SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(timestamp))

private val HealthRowCorner = 22.dp

private val OK_FG = Color(0xFF1B5E20)
private val SLOW_FG = Color(0xFF7A5B00)
private val FAIL_FG = Color(0xFFB71C1C)

/** 一行式整数滑杆（标签 | 滑杆 | 当前值）：比「标题行 + 滑杆」的整卡形态省一半以上纵向空间。 */
@Composable
private fun CompactSliderRow(
    title: String,
    value: Int,
    valueSuffix: String = "",
    valueRange: IntRange,
    step: Int,
    onValueChange: (Int) -> Unit,
    onValueChangeFinished: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .widthIn(min = 96.dp)
                .padding(end = 8.dp),
        )
        Slider(
            value = value.toFloat(),
            onValueChange = {
                onValueChange(((it - valueRange.first) / step).roundToInt() * step + valueRange.first)
            },
            onValueChangeFinished = onValueChangeFinished,
            valueRange = valueRange.first.toFloat()..valueRange.last.toFloat(),
            steps = (valueRange.last - valueRange.first) / step - 1,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = "$value$valueSuffix",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.End,
            maxLines = 1,
            modifier = Modifier
                .widthIn(min = 44.dp)
                .padding(start = 4.dp),
        )
    }
}
