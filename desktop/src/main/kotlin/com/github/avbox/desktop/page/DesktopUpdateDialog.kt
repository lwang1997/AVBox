package com.github.avbox.desktop.page

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.avbox.desktop.data.DesktopUpdateChecker
import com.github.avbox.desktop.data.DesktopUpdateInfo
import com.github.avbox.osc.ui.components.AVBoxAlertDialog
import com.github.avbox.osc.ui.platform.PlatformToast
import com.github.avbox.ui.resources.*
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import java.io.File

/**
 * 更新弹窗：设置页「点版本号手动检查」与启动静默检查共用。
 *
 * 下载进度、忙碌态都在内部自管；下载中不允许关闭，避免写了一半的安装包被当成完整文件。
 * 关闭动作交回调用方（[onDismiss]），调用方清掉自己的 info state 即可。
 */
@Composable
fun DesktopUpdateDialog(
    info: DesktopUpdateInfo,
    dataDir: File,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val installer = info.installerAsset()
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<Pair<Long, Long>?>(null) }

    AVBoxAlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        // v 由这里统一补：tag 可能带前缀也可能不带，交给 version 保证只出现一个 v
        title = { Text("发现新版本 v" + info.version) },
        text = {
            Column(
                Modifier
                    .heightIn(max = 320.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Text(
                    text = info.notes.ifBlank { "本次更新暂无说明" },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                progress?.let { (done, total) ->
                    val percent = if (total > 0) (done * 100 / total) else 0
                    Text(
                        text = "正在下载安装包：$percent%  " +
                            formatUpdateSize(done) + " / " + formatUpdateSize(total),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }
                TextButton(
                    onClick = { openReleasePage(info) },
                    modifier = Modifier.padding(top = 4.dp),
                ) { Text("打开发布页") }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy,
                onClick = {
                    if (busy) return@TextButton
                    // 没有 exe/msi 附件（或所有镜像都失败）时只能把人送去发布页
                    if (installer == null) {
                        onDismiss()
                        openReleasePage(info)
                        return@TextButton
                    }
                    busy = true
                    progress = 0L to installer.size
                    scope.launch {
                        val file = DesktopUpdateChecker.downloadInstaller(
                            asset = installer,
                            dir = File(dataDir, "updates"),
                        ) { done, total -> progress = done to total }
                        busy = false
                        progress = null
                        if (file == null) {
                            PlatformToast.show("下载失败，请打开发布页手动下载")
                        } else {
                            val launched = DesktopUpdateChecker.launchInstaller(file)
                            onDismiss()
                            if (launched) {
                                PlatformToast.show("安装程序已启动")
                            } else {
                                val openedDir = file.parentFile?.let { dir ->
                                    runCatching {
                                        java.awt.Desktop.getDesktop().open(dir)
                                        true
                                    }.getOrDefault(false)
                                } == true
                                PlatformToast.show(
                                    if (openedDir) "安装程序启动失败，已打开安装包目录，请手动双击安装"
                                    else "安装程序启动失败，请手动运行：" + file.absolutePath,
                                    long = true,
                                )
                            }
                        }
                    }
                },
            ) {
                Text(
                    when {
                        busy -> "下载中…"
                        installer != null -> "下载并安装"
                        else -> "打开发布页"
                    },
                )
            }
        },
        dismissButton = {
            TextButton(onClick = { if (!busy) onDismiss() }) {
                Text(stringResource(Res.string.common_cancel))
            }
        },
    )
}

private fun openReleasePage(info: DesktopUpdateInfo) {
    runCatching {
        java.awt.Desktop.getDesktop().browse(java.net.URI(info.pageUrl))
    }
}

internal fun formatUpdateSize(bytes: Long): String = when {
    bytes <= 0 -> "0 B"
    bytes >= 1024L * 1024 * 1024 ->
        String.format(java.util.Locale.US, "%.2f GB", bytes / 1073741824.0)
    bytes >= 1024L * 1024 ->
        String.format(java.util.Locale.US, "%.1f MB", bytes / 1048576.0)
    bytes >= 1024 ->
        String.format(java.util.Locale.US, "%.0f KB", bytes / 1024.0)
    else -> "$bytes B"
}
