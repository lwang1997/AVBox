package com.github.avbox.osc.ui.download

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel

import com.github.avbox.osc.R
import com.github.avbox.osc.bean.DownloadStatus
import com.github.avbox.osc.bean.DownloadTask
import com.github.avbox.osc.download.DownloadStorage
import com.github.avbox.osc.ui.components.AppTopBarScaffold
import com.github.avbox.osc.ui.components.AVBoxAlertDialog
import com.github.avbox.osc.ui.components.BackToTopEffect
import com.github.avbox.osc.ui.components.LoadState
import com.github.avbox.osc.ui.components.LoadStateBox
import com.github.avbox.osc.ui.components.TopBarActionBox
import com.github.avbox.osc.ui.theme.cardContainer
import com.github.avbox.ui.resources.*
import org.jetbrains.compose.resources.stringResource

private val DownloadCardCorner = 22.dp

@Composable
fun DownloadScreen(vm: DownloadViewModel, onNavigateBack: () -> Unit) {
    AppTopBarScaffold(
        titleContent = {
            Text(
                text = stringResource(Res.string.download_title),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        },
        navigationIcon = {
            TopBarActionBox(Res.drawable.ic_arrow_left, stringResource(Res.string.common_back), onClick = onNavigateBack)
        },
    ) { topPad, bottomPad ->
        DownloadTaskList(
            vm = vm,
            topPadding = topPad + 8.dp,
            bottomPadding = bottomPad + 16.dp,
            emptyBottomPadding = bottomPad,
            startInset = 0.dp,
        )
    }
}

/** 记录页里的「下载」分段：没有自己的顶栏，列表与下载中心共用。 */
@Composable
internal fun DownloadTab(navStart: Dp, navBottom: Dp) {
    val vm: DownloadViewModel = viewModel()
    DownloadTaskList(
        vm = vm,
        topPadding = 8.dp,
        bottomPadding = navBottom + 16.dp,
        emptyBottomPadding = navBottom,
        startInset = navStart,
    )
}

@Composable
private fun DownloadTaskList(
    vm: DownloadViewModel,
    topPadding: Dp,
    bottomPadding: Dp,
    emptyBottomPadding: Dp,
    startInset: Dp,
) {
    val tasks by vm.tasks.collectAsState()
    val context = LocalContext.current
    val active = tasks.filter { it.active }
    val unfinished = tasks.filter { !it.active && it.status != DownloadStatus.COMPLETED }
    val completed = tasks.filter { it.status == DownloadStatus.COMPLETED }
    val clearable = completed.size
    // 下载完成或清空后剩余空间要重新读，不能只按任务条数缓存。
    val freeBytes = remember(tasks.size, clearable) { DownloadStorage.freeBytes() }
    var pendingDelete by remember { mutableStateOf<DownloadTask?>(null) }
    var pendingClear by remember { mutableStateOf(false) }

    if (tasks.isEmpty()) {
        // 空态与历史/收藏页保持一致：存储卡固定顶部，图标+文案在内容区内居中。
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = startInset),
        ) {
            DownloadStorageCard(
                freeBytes = freeBytes,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = topPadding),
            )
            LoadStateBox(
                state = LoadState.Empty,
                emptyText = stringResource(Res.string.download_empty),
                errorText = "",
                retryText = "",
                emptyIconRes = Res.drawable.ic_empty_record,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = 16.dp, end = 16.dp, bottom = emptyBottomPadding),
            )
        }
        return
    }

    val listState = rememberLazyListState()
    BackToTopEffect(listState)
    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .padding(start = startInset),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = topPadding,
            bottom = bottomPadding,
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
            item {
                DownloadStorageCard(freeBytes)
            }
            if (clearable > 0) {
                item {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = { pendingClear = true }) {
                            Text(stringResource(Res.string.download_clear_completed))
                        }
                    }
                }
            }
            if (active.isNotEmpty()) {
                    item {
                        Text(
                            text = stringResource(Res.string.download_group_active),
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                    items(active, key = { it.id }) { task ->
                        DownloadItemCard(
                            task = task,
                            onPause = { vm.pause(task.id) },
                            onResume = { vm.resume(task.id) },
                            onCancel = { vm.cancel(task.id) },
                            onRetry = { vm.retry(task.id) },
                            onDelete = { pendingDelete = task },
                            onOpen = { vm.open(context, task) },
                            onPlay = { vm.play(context, task) },
                        )
                    }
                }
                if (unfinished.isNotEmpty()) {
                    item {
                        Text(
                            text = stringResource(Res.string.download_group_unfinished),
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                    items(unfinished, key = { it.id }) { task ->
                        DownloadItemCard(
                            task = task,
                            onPause = { vm.pause(task.id) },
                            onResume = { vm.resume(task.id) },
                            onCancel = { vm.cancel(task.id) },
                            onRetry = { vm.retry(task.id) },
                            onDelete = { pendingDelete = task },
                            onOpen = { vm.open(context, task) },
                            onPlay = { vm.play(context, task) },
                        )
                    }
                }
                if (completed.isNotEmpty()) {
                    item {
                        Text(
                            text = stringResource(Res.string.download_group_finished),
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                    items(completed, key = { it.id }) { task ->
                        DownloadItemCard(
                            task = task,
                            onPause = { vm.pause(task.id) },
                            onResume = { vm.resume(task.id) },
                            onCancel = { vm.cancel(task.id) },
                            onRetry = { vm.retry(task.id) },
                            onDelete = { pendingDelete = task },
                            onOpen = { vm.open(context, task) },
                            onPlay = { vm.play(context, task) },
                        )
                    }
                }
        }

    pendingDelete?.let { task ->
        AVBoxAlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(stringResource(Res.string.download_delete_title)) },
            text = { Text(stringResource(Res.string.download_delete_message, task.fileName)) },
            dismissButton = {
                TextButton(onClick = {
                    pendingDelete = null
                    vm.delete(task.id, false)
                }) {
                    Text(stringResource(Res.string.download_delete_record))
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingDelete = null
                    vm.delete(task.id, true)
                }) {
                    Text(stringResource(Res.string.download_delete_file))
                }
            },
        )
    }
    if (pendingClear) {
        AVBoxAlertDialog(
            onDismissRequest = { pendingClear = false },
            title = { Text(stringResource(Res.string.download_clear_title)) },
            text = { Text(stringResource(Res.string.download_clear_message, clearable)) },
            dismissButton = {
                TextButton(onClick = { pendingClear = false }) {
                    Text(stringResource(Res.string.download_batch_cancel))
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingClear = false
                    vm.clearCompleted()
                }) {
                    Text(stringResource(Res.string.download_delete_file))
                }
            },
        )
    }

}

@Composable
private fun DownloadStorageCard(freeBytes: Long, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(DownloadCardCorner),
        color = MaterialTheme.colorScheme.cardContainer,
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 12.dp)) {
            Text(
                text = stringResource(Res.string.download_storage_summary),
                style = MaterialTheme.typography.titleMedium,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = formatBytes(freeBytes) + " " + stringResource(Res.string.download_free_space),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun DownloadItemCard(
    task: DownloadTask,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onDelete: () -> Unit,
    onOpen: () -> Unit,
    onPlay: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(DownloadCardCorner),
        color = MaterialTheme.colorScheme.cardContainer,
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 12.dp)) {
            Text(
                text = task.fileName,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (!task.episodeName.isNullOrEmpty()) {
                Text(
                    text = task.episodeName.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(
                progress = { task.progressPercent / 100f },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(5.dp),
                drawStopIndicator = {},
            )
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = statusText(task),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (task.status == DownloadStatus.FAILED) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.weight(1f),
                )
                val progressText = progressDetail(task)
                if (progressText.isNotEmpty()) {
                    Text(
                        text = progressText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (task.status == DownloadStatus.DOWNLOADING && task.speedBytesPerSec > 0) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = speedText(task),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (task.status == DownloadStatus.COMPLETED && task.completedAt > 0) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = stringResource(
                        R.string.download_completed_at,
                        formatCompletedAt(task.completedAt),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                when (task.status) {
                    DownloadStatus.DOWNLOADING, DownloadStatus.MERGING, DownloadStatus.QUEUED -> {
                        TextButton(onClick = onPause) { Text(stringResource(Res.string.download_pause)) }
                        TextButton(onClick = onCancel) { Text(stringResource(Res.string.download_cancel)) }
                    }
                    DownloadStatus.PAUSED -> {
                        TextButton(onClick = onResume) { Text(stringResource(Res.string.download_resume)) }
                        TextButton(onClick = onDelete) { Text(stringResource(Res.string.download_delete)) }
                    }
                    DownloadStatus.FAILED -> {
                        TextButton(onClick = onRetry) { Text(stringResource(Res.string.download_retry)) }
                        TextButton(onClick = onDelete) { Text(stringResource(Res.string.download_delete)) }
                    }
                    DownloadStatus.COMPLETED -> {
                        TextButton(onClick = onPlay) { Text(stringResource(Res.string.download_play)) }
                        TextButton(onClick = onOpen) { Text(stringResource(Res.string.download_open_external)) }
                        TextButton(onClick = onDelete) { Text(stringResource(Res.string.download_delete)) }
                    }
                    DownloadStatus.CANCELED -> {
                        TextButton(onClick = onDelete) { Text(stringResource(Res.string.download_delete)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun progressDetail(task: DownloadTask): String {
    if (task.totalBytes > 0) {
        return formatBytes(task.downloadedBytes) + " / " + formatBytes(task.totalBytes)
    }
    if (task.segmentsTotal <= 0) return ""
    val segments = stringResource(Res.string.download_segments, task.segmentsDone, task.segmentsTotal)
    return if (task.downloadedBytes > 0) {
        formatBytes(task.downloadedBytes) + " · " + segments
    } else {
        segments
    }
}

@Composable
private fun speedText(task: DownloadTask): String {
    val speed = formatBytes(task.speedBytesPerSec)
    if (task.speedBytesPerSec <= 0) return speed
    // HLS 没有总大小，用“已下字节 / 已完成分片”估一个总大小来算剩余时间。
    val remaining = when {
        task.totalBytes > task.downloadedBytes -> task.totalBytes - task.downloadedBytes
        task.segmentsTotal > 0 && task.segmentsDone > 0 && task.downloadedBytes > 0 ->
            task.downloadedBytes / task.segmentsDone * task.segmentsTotal - task.downloadedBytes
        else -> 0L
    }
    return if (remaining > 0) {
        stringResource(
            R.string.download_speed_eta,
            speed,
            formatDuration(remaining / task.speedBytesPerSec),
        )
    } else {
        stringResource(Res.string.download_speed, speed)
    }
}

private fun formatCompletedAt(ms: Long): String {
    val then = java.util.Calendar.getInstance().apply { timeInMillis = ms }
    val now = java.util.Calendar.getInstance()
    val sameDay = then.get(java.util.Calendar.YEAR) == now.get(java.util.Calendar.YEAR) &&
        then.get(java.util.Calendar.DAY_OF_YEAR) == now.get(java.util.Calendar.DAY_OF_YEAR)
    val pattern = if (sameDay) "HH:mm" else "MM-dd HH:mm"
    return java.text.SimpleDateFormat(pattern, java.util.Locale.getDefault())
        .format(java.util.Date(ms))
}

private fun formatDuration(seconds: Long): String {
    val hours = seconds / 3600
    val minutes = (seconds % 3600) / 60
    val secs = seconds % 60
    return if (hours > 0) {
        String.format(java.util.Locale.ROOT, "%d:%02d:%02d", hours, minutes, secs)
    } else {
        String.format(java.util.Locale.ROOT, "%d:%02d", minutes, secs)
    }
}

@Composable
private fun statusText(task: DownloadTask): String = when (task.status) {
    DownloadStatus.QUEUED -> stringResource(Res.string.download_status_queued)
    DownloadStatus.DOWNLOADING -> stringResource(Res.string.download_status_downloading)
    DownloadStatus.MERGING -> stringResource(Res.string.download_status_merging)
    DownloadStatus.PAUSED -> stringResource(Res.string.download_status_paused)
    DownloadStatus.COMPLETED -> stringResource(Res.string.download_status_completed)
    DownloadStatus.FAILED -> task.error ?: stringResource(Res.string.download_status_failed)
    DownloadStatus.CANCELED -> stringResource(Res.string.download_status_canceled)
}

private fun formatBytes(bytes: Long): String {
    if (bytes <= 0) return "0 B"
    val units = arrayOf("B", "KB", "MB", "GB", "TB")
    var value = bytes.toDouble()
    var index = 0
    while (value >= 1024 && index < units.lastIndex) {
        value /= 1024
        index++
    }
    return if (index == 0) {
        value.toLong().toString() + " " + units[index]
    } else {
        String.format(java.util.Locale.ROOT, "%.1f %s", value, units[index])
    }
}
