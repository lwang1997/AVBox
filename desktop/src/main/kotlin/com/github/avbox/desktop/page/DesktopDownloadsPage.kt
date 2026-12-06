package com.github.avbox.desktop.page

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.avbox.desktop.data.DesktopDownloadManager
import com.github.avbox.desktop.data.DesktopSourceClient
import com.github.avbox.osc.bean.DownloadKind
import com.github.avbox.osc.bean.DownloadStatus
import com.github.avbox.osc.bean.DownloadTask
import com.github.avbox.osc.bean.SourceBean
import com.github.avbox.osc.download.DownloadSettings
import com.github.avbox.osc.ui.platform.PlatformToast
import com.github.avbox.ui.resources.Res
import com.github.avbox.ui.resources.download_cancel
import com.github.avbox.ui.resources.download_delete
import com.github.avbox.ui.resources.download_empty
import com.github.avbox.ui.resources.download_pause
import com.github.avbox.ui.resources.download_play
import com.github.avbox.ui.resources.download_resume
import com.github.avbox.ui.resources.download_segments
import com.github.avbox.ui.resources.download_status_canceled
import com.github.avbox.ui.resources.download_status_completed
import com.github.avbox.ui.resources.download_status_downloading
import com.github.avbox.ui.resources.download_status_failed
import com.github.avbox.ui.resources.download_status_merging
import com.github.avbox.ui.resources.download_status_paused
import com.github.avbox.ui.resources.download_status_queued
import org.jetbrains.compose.resources.stringResource

/**
 * 桌面端下载内容：任务来自 [DesktopDownloadManager]（Room 持久化）。
 *
 * 记录页的「下载」分段直接嵌入本内容（与手机端 RecordsPage 的 DownloadTab 对齐），
 * 因此这里不带头栏，只负责开关与任务列表。
 */
@Composable
internal fun DesktopDownloadsContent(
    navStart: Dp = 0.dp,
    navBottom: Dp = 0.dp,
    modifier: Modifier = Modifier,
) {
    val tasks by DesktopDownloadManager.tasks.collectAsState()
    var autoResume by remember { mutableStateOf(DownloadSettings.autoResume) }

    Column(
        modifier
            .fillMaxSize()
            .padding(start = navStart, bottom = navBottom),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = "启动时自动续传",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "继续上次仍在排队/下载的任务，手动暂停的保持暂停",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(onClick = { DesktopDownloadManager.openFolder() }) {
                Text("打开目录")
            }
            Switch(
                checked = autoResume,
                onCheckedChange = {
                    autoResume = it
                    DownloadSettings.autoResume = it
                },
            )
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (tasks.isEmpty()) {
                Text(
                    text = stringResource(Res.string.download_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.Center),
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(tasks, key = { it.id }) { task ->
                        DownloadRow(task)
                    }
                }
            }
        }
    }
}

@Composable
private fun DownloadRow(task: DownloadTask) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(
            Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = listOfNotNull(task.vodName, task.episodeName)
                            .filter { it.isNotBlank() }
                            .joinToString(" · ")
                            .ifBlank { task.fileName },
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = statusText(task),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (task.status == DownloadStatus.FAILED) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (task.speedBytesPerSec > 0) {
                    Text(
                        text = formatSpeed(task.speedBytesPerSec),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (task.status != DownloadStatus.COMPLETED) {
                LinearProgressIndicator(
                    progress = { task.progressPercent / 100f },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = progressText(task),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                when (task.status) {
                    DownloadStatus.DOWNLOADING, DownloadStatus.QUEUED, DownloadStatus.MERGING ->
                        TextButton(onClick = { DesktopDownloadManager.pause(task.id) }) {
                            Text(stringResource(Res.string.download_pause))
                        }

                    DownloadStatus.PAUSED, DownloadStatus.FAILED ->
                        TextButton(onClick = { DesktopDownloadManager.resume(task.id) }) {
                            Text(stringResource(Res.string.download_resume))
                        }

                    else -> Unit
                }
                if (task.status == DownloadStatus.DOWNLOADING || task.status == DownloadStatus.QUEUED) {
                    TextButton(onClick = { DesktopDownloadManager.cancel(task.id) }) {
                        Text(stringResource(Res.string.download_cancel))
                    }
                }
                if (task.status == DownloadStatus.COMPLETED) {
                    TextButton(onClick = { playDownloaded(task) }) {
                        Text(stringResource(Res.string.download_play))
                    }
                }
                TextButton(onClick = { DesktopDownloadManager.openFolder(task.id) }) { Text("打开") }
                TextButton(onClick = { DesktopDownloadManager.remove(task.id) }) {
                    Text(stringResource(Res.string.download_delete))
                }
            }
        }
    }
}

@Composable
private fun statusText(task: DownloadTask): String = when (task.status) {
    DownloadStatus.QUEUED -> stringResource(Res.string.download_status_queued)
    DownloadStatus.DOWNLOADING -> stringResource(Res.string.download_status_downloading)
    DownloadStatus.MERGING -> stringResource(Res.string.download_status_merging)
    DownloadStatus.PAUSED -> stringResource(Res.string.download_status_paused)
    DownloadStatus.COMPLETED -> stringResource(Res.string.download_status_completed)
    DownloadStatus.FAILED -> stringResource(Res.string.download_status_failed)
    DownloadStatus.CANCELED -> stringResource(Res.string.download_status_canceled)
}

@Composable
private fun progressText(task: DownloadTask): String {
    if (task.status == DownloadStatus.COMPLETED) return task.fileName
    val percent = task.progressPercent
    return if (task.kind == DownloadKind.HLS && task.segmentsTotal > 0) {
        "$percent% · " + stringResource(
            Res.string.download_segments,
            task.segmentsDone,
            task.segmentsTotal,
        )
    } else if (task.totalBytes > 0) {
        "$percent% · " + formatBytes(task.downloadedBytes) + " / " + formatBytes(task.totalBytes)
    } else {
        "$percent% · " + formatBytes(task.downloadedBytes)
    }
}

private fun formatBytes(bytes: Long): String {
    if (bytes < 1024) return bytes.toString() + " B"
    val kb = bytes / 1024.0
    if (kb < 1024) return String.format("%.1f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024) return String.format("%.1f MB", mb)
    return String.format("%.2f GB", mb / 1024.0)
}

private fun formatSpeed(bytesPerSec: Long): String = formatBytes(bytesPerSec) + "/s"

/** 已完成任务直接用内置 mpv 播放本地文件。 */
private fun playDownloaded(task: DownloadTask) {
    val file = java.io.File(DesktopDownloadManager.directory(), task.fileName)
    if (!file.exists()) {
        PlatformToast.show("文件不存在，可能已被删除")
        return
    }
    DesktopPlayerLauncher.open(
        PlayerLaunch(
            url = file.absolutePath,
            title = task.vodName?.takeIf { it.isNotBlank() } ?: file.name,
            episodes = emptyList(),
            index = 0,
            client = DesktopSourceClient(),
            source = SourceBean().apply {
                key = "local"
                name = "本地文件"
            },
            playFlag = null,
            localFile = true,
        ),
    )
}
