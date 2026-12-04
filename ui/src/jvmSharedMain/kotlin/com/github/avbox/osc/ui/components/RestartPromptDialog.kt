package com.github.avbox.osc.ui.components

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import com.github.avbox.osc.ui.platform.PlatformApp
import com.github.avbox.ui.resources.Res
import com.github.avbox.ui.resources.settings_restart_later
import com.github.avbox.ui.resources.settings_restart_now
import com.github.avbox.ui.resources.settings_restart_title
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * 设置写入（手动下载设置 / 恢复备份）后提示重启。
 *
 * 主题、语言、接口源等状态对象都是"进程启动时读一次 KV"的快照，下载/恢复只是直接写 KV，
 * 不会刷新这些内存状态；只重建 Activity 也不够（语言在 attachBaseContext 里就固定了），
 * 因此给用户一个明确的重启入口，而不是让改动静默地"看起来没生效"。
 */
@Composable
fun RestartPromptDialog(message: StringResource, onDismiss: () -> Unit) {
    AVBoxAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.settings_restart_title)) },
        text = { Text(stringResource(message)) },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(Res.string.settings_restart_later))
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                PlatformApp.restart()
            }) {
                Text(stringResource(Res.string.settings_restart_now))
            }
        },
    )
}
