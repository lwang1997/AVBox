package com.github.avbox.osc.ui.download

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.R
import com.github.avbox.osc.download.DownloadConflictPrompt
import com.github.avbox.osc.ui.components.AVBoxAlertDialog

/**
 * 下载同名冲突的三选一询问（跳过 / 加序号 / 覆盖），
 * 与全项目对话框风格一致（AVBoxAlertDialog）。
 */
@Composable
internal fun DownloadConflictDialog(
    prompt: DownloadConflictPrompt,
) {
    AVBoxAlertDialog(
        onDismissRequest = { prompt.cancel() },
        title = { Text(stringResource(R.string.download_exists_title)) },
        text = { Text(stringResource(R.string.download_exists_message, prompt.fileName)) },
        dismissButton = {
            TextButton(onClick = { prompt.skip() }) {
                Text(stringResource(R.string.download_exists_skip))
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { prompt.keep() }) {
                    Text(stringResource(R.string.download_exists_keep))
                }
                TextButton(onClick = { prompt.overwrite() }) {
                    Text(stringResource(R.string.download_exists_overwrite))
                }
            }
        },
    )
}
