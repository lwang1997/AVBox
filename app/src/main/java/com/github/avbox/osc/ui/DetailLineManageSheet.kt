package com.github.avbox.osc.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.R
import com.github.avbox.osc.data.LineRule
import com.github.avbox.osc.ui.components.AVBoxBottomSheet
import com.github.avbox.ui.resources.*
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun DetailLineManageSheet(
    flags: List<String>,
    rules: Map<String, LineRule>,
    onDismissRequest: () -> Unit,
    onChange: (Map<String, LineRule>) -> Unit,
    onRestore: () -> Unit,
) {
    val initialOrder = remember(flags, rules) {
        flags.withIndex()
            .sortedWith(compareBy({ rules[it.value]?.order ?: Int.MAX_VALUE }, { it.index }))
            .map { it.value }
    }
    var ordered by remember { mutableStateOf(initialOrder) }
    var working by remember { mutableStateOf(rules) }
    var renameTarget by remember { mutableStateOf<String?>(null) }
    var renameText by remember { mutableStateOf("") }

    fun commit(next: Map<String, LineRule>) {
        working = next
        onChange(next)
    }

    fun reorder(from: Int, to: Int) {
        if (to !in ordered.indices) return
        val list = ordered.toMutableList()
        val moved = list.removeAt(from)
        list.add(to, moved)
        ordered = list
        commit(
            working.mapValues { (flag, rule) ->
                val index = list.indexOf(flag)
                if (index >= 0) rule.copy(order = index) else rule
            },
        )
    }

    AVBoxBottomSheet(
        onDismissRequest = onDismissRequest,
        title = stringResource(Res.string.detail_line_manage_title),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        val editing = renameTarget
        if (editing != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    singleLine = true,
                    placeholder = { Text(stringResource(Res.string.detail_line_rename_hint)) },
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = {
                        val rule = working[editing] ?: LineRule()
                        commit(
                            working + (
                                editing to rule.copy(displayName = renameText.trim().ifEmpty { null })
                                ),
                        )
                        renameTarget = null
                    },
                ) {
                    Text(stringResource(Res.string.common_confirm))
                }
                TextButton(onClick = { renameTarget = null }) {
                    Text(stringResource(Res.string.common_cancel))
                }
            }
        }
        ordered.forEachIndexed { index, flag ->
            val rule = working[flag] ?: LineRule()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = rule.displayName?.takeIf { it.isNotBlank() } ?: flag,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (rule.isDefault) {
                        Text(
                            text = stringResource(Res.string.detail_line_default),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                TextButton(
                    onClick = {
                        renameText = rule.displayName.orEmpty()
                        renameTarget = flag
                    },
                ) {
                    Text(stringResource(Res.string.detail_line_rename))
                }
                TextButton(onClick = { reorder(index, index - 1) }, enabled = index > 0) {
                    Text(stringResource(Res.string.detail_line_move_up))
                }
                TextButton(
                    onClick = { reorder(index, index + 1) },
                    enabled = index < ordered.lastIndex,
                ) {
                    Text(stringResource(Res.string.detail_line_move_down))
                }
                Switch(
                    checked = !rule.hidden,
                    onCheckedChange = { visible ->
                        commit(working + (flag to rule.copy(hidden = !visible)))
                    },
                )
                TextButton(
                    onClick = {
                        commit(
                            working.mapValues { (key, value) ->
                                value.copy(isDefault = key == flag)
                            },
                        )
                    },
                ) {
                    Text(stringResource(Res.string.detail_line_set_default))
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onRestore) {
                Text(stringResource(Res.string.detail_line_restore))
            }
            Spacer(Modifier.width(8.dp))
            TextButton(onClick = onDismissRequest) {
                Text(stringResource(Res.string.detail_line_manage_done))
            }
        }
    }
}
