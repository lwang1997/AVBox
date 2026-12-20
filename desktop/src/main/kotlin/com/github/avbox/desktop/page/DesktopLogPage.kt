package com.github.avbox.desktop.page

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.avbox.osc.ui.components.AppTopBarScaffold
import com.github.avbox.osc.ui.components.CapsuleSegmentedButton
import com.github.avbox.osc.ui.components.SegmentOption
import com.github.avbox.osc.ui.components.SettingsCard
import com.github.avbox.osc.ui.components.SettingsCardPosition
import com.github.avbox.osc.ui.components.SettingsGroup
import com.github.avbox.osc.ui.components.SettingsRow
import com.github.avbox.osc.ui.components.SettingsSwitchRow
import com.github.avbox.osc.ui.components.TopBarActionBox
import com.github.avbox.osc.ui.platform.PlatformToast
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.KV
import com.github.avbox.osc.util.KVKeys
import com.github.avbox.ui.resources.Res
import com.github.avbox.ui.resources.common_back
import com.github.avbox.ui.resources.ic_arrow_left
import com.github.avbox.ui.resources.ic_delete
import com.github.avbox.ui.resources.ic_export
import com.github.avbox.ui.resources.ic_more_vert
import com.github.avbox.ui.resources.ic_settings_api
import com.github.avbox.ui.resources.ic_settings_log
import com.github.avbox.ui.resources.log_clear
import com.github.avbox.ui.resources.log_cleared
import com.github.avbox.ui.resources.log_empty
import com.github.avbox.ui.resources.log_export
import com.github.avbox.ui.resources.log_export_done
import com.github.avbox.ui.resources.log_export_failed
import com.github.avbox.ui.resources.log_file_path
import com.github.avbox.ui.resources.log_file_save
import com.github.avbox.ui.resources.log_level_debug
import com.github.avbox.ui.resources.log_level_error
import com.github.avbox.ui.resources.log_level_none
import com.github.avbox.ui.resources.player_menu_more
import com.github.avbox.ui.resources.settings_logs_tab_runtime
import com.github.avbox.ui.resources.settings_logs_title
import com.github.avbox.ui.resources.source_tools_tab_netlog
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 桌面日志页：与手机端「日志记录」同版式 —— 顶栏 + 分段（运行日志 / 局域网网络日志）。
 *
 * 运行日志读 [AppLog] 的环形缓冲（与手机端同一份数据源），局域网日志复用
 * [DesktopNetLogPanel]。局域网日志放在这里而不是「源诊断」，与手机端一致。
 */
@Composable
fun DesktopLogPage(modifier: Modifier = Modifier, onBack: (() -> Unit)? = null) {
    var tab by remember { mutableIntStateOf(0) }
    AppTopBarScaffold(
        modifier = modifier,
        collapseEnabled = false,
        titleContent = {
            Text(
                text = stringResource(Res.string.settings_logs_title),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        },
        navigationIcon = if (onBack != null) {
            {
                TopBarActionBox(
                    iconRes = Res.drawable.ic_arrow_left,
                    contentDescription = stringResource(Res.string.common_back),
                    onClick = onBack,
                )
            }
        } else {
            null
        },
    ) { topPad, bottomPad ->
        Column(Modifier.fillMaxSize()) {
            CapsuleSegmentedButton(
                options = listOf(
                    SegmentOption(
                        label = stringResource(Res.string.settings_logs_tab_runtime),
                        value = 0,
                        iconPainter = painterResource(Res.drawable.ic_settings_log),
                    ),
                    SegmentOption(
                        label = stringResource(Res.string.source_tools_tab_netlog),
                        value = 1,
                        iconPainter = painterResource(Res.drawable.ic_settings_api),
                    ),
                ),
                selectedValue = tab,
                onOptionSelected = { tab = it },
                containerColor = MaterialTheme.colorScheme.surfaceBright,
                stableShape = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = topPad + 8.dp),
            )
            Box(Modifier.weight(1f)) {
                AnimatedContent(
                    targetState = tab,
                    transitionSpec = {
                        val toRight = targetState > initialState
                        (
                            slideInHorizontally(spring(stiffness = Spring.StiffnessMedium)) { full ->
                                if (toRight) full / 4 else -full / 4
                            } + fadeIn(spring(stiffness = Spring.StiffnessMedium))
                            ).togetherWith(
                            slideOutHorizontally(spring(stiffness = Spring.StiffnessMedium)) { full ->
                                if (toRight) -full / 4 else full / 4
                            } + fadeOut(spring(stiffness = Spring.StiffnessMedium)),
                        )
                    },
                    label = "logsSegment",
                ) { mode ->
                    if (mode == 0) {
                        RuntimeLogPanel(bottomPad)
                    } else {
                        DesktopNetLogPanel(bottomPadding = bottomPad)
                    }
                }
            }
        }
    }
}

/** 运行日志：级别、落盘、清空、导出 + 实时列表（与手机端 RuntimeLogPanel 同构）。 */
@Composable
private fun RuntimeLogPanel(bottomPadding: Dp) {
    var level by remember { mutableStateOf(KV.get(KVKeys.LOG_LEVEL, 0)) }
    var lines by remember { mutableStateOf(AppLog.snapshot()) }
    var fileEnabled by remember { mutableStateOf(AppLog.isFileLogEnabled()) }
    var logFilePath by remember(fileEnabled) { mutableStateOf(AppLog.fileLogPath()) }
    // 落盘、导出属于低频操作，折叠起来把垂直空间让给日志列表
    var optionsOpen by remember { mutableStateOf(false) }
    val exportDoneText = stringResource(Res.string.log_export_done)
    val exportFailedText = stringResource(Res.string.log_export_failed)
    val clearedText = stringResource(Res.string.log_cleared)

    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            lines = AppLog.snapshot()
        }
    }

    val listState = rememberLazyListState()
    LaunchedEffect(lines.size) {
        if (lines.isNotEmpty()) listState.animateScrollToItem(lines.size - 1)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
            .padding(top = 12.dp, bottom = bottomPadding + 8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CapsuleSegmentedButton(
                options = listOf(
                    SegmentOption(label = stringResource(Res.string.log_level_debug), value = 0),
                    SegmentOption(label = stringResource(Res.string.log_level_error), value = 1),
                    SegmentOption(label = stringResource(Res.string.log_level_none), value = 2),
                ),
                selectedValue = level.coerceIn(0, 2),
                onOptionSelected = { idx ->
                    level = idx
                    KV.put(KVKeys.LOG_LEVEL, idx)
                },
                containerColor = MaterialTheme.colorScheme.surfaceBright,
                stableShape = true,
                modifier = Modifier.weight(1f),
            )
            IconButton(
                onClick = {
                    AppLog.clearAll()
                    lines = AppLog.snapshot()
                    PlatformToast.show(clearedText)
                },
            ) {
                Icon(
                    painter = painterResource(Res.drawable.ic_delete),
                    contentDescription = stringResource(Res.string.log_clear),
                )
            }
            IconButton(onClick = { optionsOpen = !optionsOpen }) {
                Icon(
                    painter = painterResource(Res.drawable.ic_more_vert),
                    contentDescription = stringResource(Res.string.player_menu_more),
                )
            }
        }

        AnimatedVisibility(visible = optionsOpen) {
            SettingsGroup(title = null) {
                SettingsCard(SettingsCardPosition.FIRST) {
                    SettingsSwitchRow(
                        title = stringResource(Res.string.log_file_save),
                        subtitle = logFilePath.takeIf { it.isNotEmpty() }
                            ?.let { stringResource(Res.string.log_file_path, it) },
                        leadingIconRes = Res.drawable.ic_settings_log,
                        checked = fileEnabled,
                        onCheckedChange = { enabled ->
                            fileEnabled = enabled
                            AppLog.setFileLogEnabled(enabled)
                            logFilePath = AppLog.fileLogPath()
                        },
                    )
                }
                SettingsCard(SettingsCardPosition.LAST) {
                    SettingsRow(
                        title = stringResource(Res.string.log_export),
                        leadingIconRes = Res.drawable.ic_export,
                        onClick = { exportLogs(exportDoneText, exportFailedText) },
                    )
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        if (lines.isEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth().weight(1f),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(Res.string.log_empty),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            val fmt = remember { SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US) }
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxWidth().weight(1f),
            ) {
                items(lines) { line ->
                    Text(
                        text = "${fmt.format(Date(line.time))} ${line.level} ${line.text}",
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontSize = 11.sp,
                            lineHeight = 15.sp,
                        ),
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp, vertical = 1.dp),
                    )
                }
            }
        }
    }
}

/** 导出到日志目录（`~/.avbox/log/AVBox_log_时间戳.log`）；桌面端没有分享面板，落盘后给路径。 */
private fun exportLogs(doneText: String, failedText: String) {
    runCatching {
        val dir = AppLog.sink.logDirectory() ?: File(System.getProperty("user.home"), ".avbox/log")
        dir.mkdirs()
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val file = File(dir, "AVBox_log_$stamp.log")
        file.writeText(AppLog.exportText())
        file.absolutePath
    }.onSuccess { path ->
        PlatformToast.show(doneText + ": " + path)
    }.onFailure { error ->
        AppLog.e("DesktopLog", "export failed", error)
        PlatformToast.show(failedText)
    }
}
