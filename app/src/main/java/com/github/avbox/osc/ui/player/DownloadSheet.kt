package com.github.avbox.osc.ui.player

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource

import com.github.avbox.osc.R
import com.github.avbox.osc.player.state.DownloadSheetState
import com.github.avbox.osc.ui.components.AVBoxBottomSheet
import com.github.avbox.ui.resources.*
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun DownloadSheet(
    state: DownloadSheetState,
    onDismiss: () -> Unit,
) {
    AVBoxBottomSheet(
        onDismissRequest = onDismiss,
        title = stringResource(Res.string.download_sheet_title),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(
                    start = playerDim(R.dimen.vs_30),
                    end = playerDim(R.dimen.vs_30),
                    bottom = playerDim(R.dimen.vs_30),
                ),
        ) {
            Text(
                text = state.title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (state.episodeName.isNotEmpty()) {
                Spacer(Modifier.height(playerDim(R.dimen.vs_10)))
                Text(
                    text = state.episodeName,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(playerDim(R.dimen.vs_10)))
            Row(Modifier.fillMaxWidth()) {
                Text(
                    text = state.kindLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = state.fileName,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(playerDim(R.dimen.vs_10)))
            Text(
                text = stringResource(Res.string.download_save_to),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!state.warning.isNullOrEmpty()) {
                Spacer(Modifier.height(playerDim(R.dimen.vs_10)))
                Text(
                    text = state.warning.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            Spacer(Modifier.height(playerDim(R.dimen.vs_30)))
            SheetButton(
                text = stringResource(Res.string.download_method_builtin),
                iconRes = Res.drawable.ic_download,
                onClick = {
                    onDismiss()
                    state.onStartBuiltin()
                },
                modifier = Modifier.fillMaxWidth(),
            )
            if (state.idmAvailable) {
                Spacer(Modifier.height(playerDim(R.dimen.vs_20)))
                SheetButton(
                    // 装了哪个就用哪个名字：1DM / 1DM+ / 1DM Lite。
                    text = stringResource(Res.string.download_method_use_external, state.externalLabel),
                    iconRes = Res.drawable.ic_download,
                    onClick = {
                        onDismiss()
                        state.onStartIdm()
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(Modifier.height(playerDim(R.dimen.vs_20)))
            SheetButton(
                text = stringResource(Res.string.download_copy_link),
                onClick = {
                    state.onCopy()
                    onDismiss()
                },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(playerDim(R.dimen.vs_20)))
            TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(Res.string.download_batch_cancel))
            }
        }
    }
}
