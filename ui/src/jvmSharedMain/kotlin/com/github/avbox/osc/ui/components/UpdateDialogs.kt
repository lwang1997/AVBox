package com.github.avbox.osc.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.io.FileUtils
import com.github.avbox.osc.ui.i18n.stringResourceEscaped
import com.github.avbox.osc.util.update.DownloadState
import com.github.avbox.osc.util.update.UpdateInfo
import java.io.File
import kotlin.math.roundToInt
import com.github.avbox.ui.resources.*
import org.jetbrains.compose.resources.stringResource

/** 更新说明区（弹窗内可滚动部分）的高度上限。 */
private val UpdateNotesMaxHeight = 300.dp

/** 进度条永远占位的高度：非下载时留空，保证状态切换不改弹窗高度。 */
private val UpdateBarSlotHeight = 12.dp

/** 状态文案行固定一行高（超长省略号），空闲时显示安装包大小。 */
private val UpdateStatusLineHeight = 20.dp

private val UpdateStatusSlotHeight = UpdateBarSlotHeight + 4.dp + UpdateStatusLineHeight

/**
 * 新版本信息弹窗：启动提示与设置页手动检查共用。
 *
 * - 下载中**不可**通过返回键 / 点遮罩收起（那两条路也不会取消下载），
 *   只有「取消下载」能停；
 * - 下载进度固定在更新说明下方，不跟着说明滚动；
 * - **弹窗高度全程不变**：进度条位 + 状态文案行 + 勾选框都固定占位，
 *   检查中 / 准备中 / 下载中 / 失败 / 完成之间切换只换文案，不再上下跳动；
 * - 「不再自动提醒此版本更新」勾选后，启动与后台检查都不再弹本版本，
 *   设置页手动检查仍可用；
 * - 「用浏览器打开」恒定占位（下载中 / 已就绪时禁用），点击交给系统默认浏览器下载。
 */
@Composable
fun UpdateAvailableDialog(
    info: UpdateInfo,
    download: DownloadState,
    checking: Boolean,
    muted: Boolean,
    onUpdate: () -> Unit,
    onCancelDownload: () -> Unit,
    onInstall: (File) -> Unit,
    onOpenBrowser: () -> Unit,
    onDismiss: () -> Unit,
    onMuteChange: (Boolean) -> Unit,
) {
    val busy = download is DownloadState.Preparing || download is DownloadState.Downloading
    val dismissButton: (@Composable () -> Unit)? = if (busy) {
        null
    } else {
        {
            TextButton(onClick = onDismiss) {
                Text(stringResource(Res.string.update_later))
            }
        }
    }
    AVBoxAlertDialog(
        // busy 时两条手势/按键路径都直接吞掉：既不收起也不取消，只能点「取消下载」
        onDismissRequest = { if (!busy) onDismiss() },
        dismissible = !busy,
        title = { Text(stringResource(Res.string.update_available_title, info.versionName)) },
        text = {
            UpdateDialogBody(
                info = info,
                download = download,
                checking = checking,
                muted = muted,
                onMuteChange = onMuteChange,
                onOpenBrowser = onOpenBrowser,
            )
        },
        dismissButton = dismissButton,
        confirmButton = {
            when (download) {
                is DownloadState.Preparing, is DownloadState.Downloading -> {
                    TextButton(onClick = onCancelDownload) {
                        Text(stringResource(Res.string.update_cancel_download))
                    }
                }

                is DownloadState.Ready -> {
                    TextButton(onClick = { onInstall(download.file) }) {
                        Text(stringResource(Res.string.update_install))
                    }
                }

                is DownloadState.Failed -> {
                    TextButton(onClick = onUpdate) {
                        Text(stringResource(Res.string.update_retry))
                    }
                }

                else -> {
                    TextButton(onClick = onUpdate, enabled = !checking) {
                        Text(stringResource(Res.string.update_now))
                    }
                }
            }
        },
    )
}

@Composable
private fun UpdateDialogBody(
    info: UpdateInfo,
    download: DownloadState,
    checking: Boolean,
    muted: Boolean,
    onMuteChange: (Boolean) -> Unit,
    onOpenBrowser: () -> Unit,
) {
    // 勾选状态只在本弹窗内维护：初值来自 [muted]，勾选立即回调落盘
    var muteChecked by remember(info.versionName) { mutableStateOf(muted) }
    Column(modifier = Modifier.fillMaxWidth()) {
        // 更新说明自己滚，高度封顶；说明内容不随状态变，因此这一段高度恒定
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = UpdateNotesMaxHeight)
                .verticalScroll(rememberScrollState()),
        ) {
            Text(
                text = info.notes.ifBlank { stringResource(Res.string.update_notes_empty) },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        // 状态槽：进度条位 + 文案行固定占位，只换内容不换高度
        UpdateStatusSlot(info = info, download = download, checking = checking)
        UpdateMuteRow(
            checked = muteChecked,
            onCheckedChange = {
                muteChecked = it
                onMuteChange(it)
            },
        )
        // 「用浏览器打开」入口恒定占位（下载中 / 已就绪时只是禁用），不改弹窗高度
        UpdateBrowserRow(
            enabled = download !is DownloadState.Preparing &&
                download !is DownloadState.Downloading &&
                download !is DownloadState.Ready,
            onClick = onOpenBrowser,
        )
    }
}

/**
 * 「用浏览器打开」：把 APK 直链交给系统默认浏览器下载，
 * 内部下载失败时的兜底路径。
 */
@Composable
private fun UpdateBrowserRow(enabled: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp),
        horizontalArrangement = Arrangement.Start,
    ) {
        TextButton(onClick = onClick, enabled = enabled) {
            Text(
                text = stringResource(Res.string.update_open_browser),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun UpdateStatusSlot(
    info: UpdateInfo,
    download: DownloadState,
    checking: Boolean,
) {
    val scheme = MaterialTheme.colorScheme
    val failed = download is DownloadState.Failed
    val text = when (download) {
        is DownloadState.Downloading -> {
            val base = stringResourceEscaped(
                Res.string.update_downloading,
                (downloadFraction(download) * 100).roundToInt(),
            )
            // 速度是「卡住还是在下」的唯一现场证据：卡住时它会掉到 0KB/s，
            // 比 1% 刻度的进度条灵敏得多，所以哪怕为 0 也照常显示
            "$base · ${FileUtils.formatCacheSize(download.speedBps)}/s"
        }

        is DownloadState.Preparing -> stringResource(Res.string.update_preparing)
        is DownloadState.Failed -> stringResource(
            Res.string.update_download_failed,
            download.message,
        )

        else -> if (checking) {
            stringResource(Res.string.update_checking)
        } else {
            stringResource(Res.string.update_size, FileUtils.formatCacheSize(info.sizeBytes))
        }
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(UpdateStatusSlotHeight),
    ) {
        // 进度条位：固定 12dp，只有下载中才有条，其余时候留空
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(UpdateBarSlotHeight),
            contentAlignment = Alignment.BottomStart,
        ) {
            if (download is DownloadState.Downloading) {
                LinearProgressIndicator(
                    progress = { downloadFraction(download) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp),
                    trackColor = scheme.surfaceContainerHighest,
                    drawStopIndicator = {},
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = if (failed) scheme.error else scheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .fillMaxWidth()
                .height(UpdateStatusLineHeight),
        )
    }
}

private fun downloadFraction(download: DownloadState.Downloading): Float =
    if (download.total > 0) {
        (download.bytes.toFloat() / download.total).coerceIn(0f, 1f)
    } else {
        0f
    }

@Composable
private fun UpdateMuteRow(checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(
            checked = checked,
            onCheckedChange = onCheckedChange,
        )
        Text(
            text = stringResource(Res.string.update_mute_version),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .weight(1f)
                .clickable { onCheckedChange(!checked) },
        )
    }
}
