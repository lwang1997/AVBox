package com.github.avbox.osc.ui.page

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.widget.Toast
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.github.avbox.osc.R
import com.github.avbox.osc.ui.components.AppTopBarScaffold
import com.github.avbox.osc.ui.components.CapsuleSegmentedButton
import com.github.avbox.osc.ui.components.SegmentOption
import com.github.avbox.osc.ui.components.SettingsCard
import com.github.avbox.osc.ui.components.SettingsCardPosition
import com.github.avbox.osc.ui.components.SettingsGroup
import com.github.avbox.osc.ui.components.SettingsRow
import com.github.avbox.osc.ui.components.SettingsSwitchRow
import com.github.avbox.osc.ui.components.TopBarActionBox
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.KV
import com.github.avbox.osc.util.KVKeys
import com.github.avbox.osc.util.PermissionHelper
import kotlinx.coroutines.delay
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.github.avbox.ui.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/**
 * 日志记录：运行日志与局域网网络日志共用这个入口，用顶部分段控件切换。
 *
 * 局域网日志放在这里而不是「源诊断」，是因为源诊断已有两个分段，第三个标题在手机上会被截断；
 * 而且它本身就是一种日志，和运行日志放在一起更符合使用直觉。
 */
@Composable
fun LogViewScreen(onNavigateBack: () -> Unit) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    AppTopBarScaffold(
        titleContent = {
            Text(
                text = stringResource(Res.string.settings_logs_title),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        },
        navigationIcon = {
            TopBarActionBox(
                Res.drawable.ic_arrow_left,
                stringResource(Res.string.common_back),
                onClick = onNavigateBack,
            )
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
                        LanNetLogPanel(bottomPad)
                    }
                }
            }
        }
    }
}

/** 运行日志（AppLog 缓冲）：级别、落盘、清空、导出 + 实时列表。 */
@Composable
private fun RuntimeLogPanel(bottomPadding: Dp) {
    val context = LocalContext.current
    var level by remember { mutableStateOf(KV.get(KVKeys.LOG_LEVEL, 0)) }
    var lines by remember { mutableStateOf(AppLog.snapshot()) }
    var fileEnabled by remember { mutableStateOf(AppLog.isFileLogEnabled()) }
    var logFilePath by remember(fileEnabled) { mutableStateOf(AppLog.fileLogPath()) }
    // 落盘、导出属于低频操作，折叠起来把垂直空间让给日志列表
    var optionsOpen by rememberSaveable { mutableStateOf(false) }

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
        // 常驻只留「级别 + 清空 + 更多」一行，落盘 / 导出收进「更多」，把高度让给日志列表
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CapsuleSegmentedButton(
                options = listOf(
                    SegmentOption(
                        label = stringResource(Res.string.log_level_debug),
                        value = 0,
                    ),
                    SegmentOption(
                        label = stringResource(Res.string.log_level_error),
                        value = 1,
                    ),
                    SegmentOption(
                        label = stringResource(Res.string.log_level_none),
                        value = 2,
                    ),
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
                    Toast.makeText(context, context.getString(R.string.log_cleared), Toast.LENGTH_SHORT).show()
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
                            if (enabled) {
                                // 写存储根目录需要"所有文件访问"；未授权时先申请，拒绝则退回应用外部目录
                                val activity = context as? Activity
                                if (activity != null && !PermissionHelper.isStorageGranted(activity)) {
                                    PermissionHelper.requestStorage(activity) { _, _ ->
                                        logFilePath = AppLog.fileLogPath()
                                    }
                                }
                            }
                        },
                    )
                }
                SettingsCard(SettingsCardPosition.LAST) {
                    SettingsRow(
                        title = stringResource(Res.string.log_export),
                        leadingIconRes = Res.drawable.ic_export,
                        onClick = { exportLogs(context) },
                    )
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        if (lines.isEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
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
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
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

private fun exportLogs(context: Context) {
    try {
        val text = AppLog.exportText()
        val dir = File(context.getExternalFilesDir(null), "logs").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val file = File(dir, "AVBox_log_$stamp.log")
        file.writeText(text)
        Toast.makeText(
            context,
            context.getString(R.string.log_export_done) + ": " + file.absolutePath,
            Toast.LENGTH_LONG,
        ).show()
        val uri = FileProvider.getUriForFile(
            context,
            context.packageName + ".fileprovider",
            file,
        )
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "AVBox log")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, null))
    } catch (t: Throwable) {
        AppLog.e("LogView", "export failed", t)
        Toast.makeText(
            context,
            context.getString(R.string.log_export_failed),
            Toast.LENGTH_SHORT,
        ).show()
    }
}
