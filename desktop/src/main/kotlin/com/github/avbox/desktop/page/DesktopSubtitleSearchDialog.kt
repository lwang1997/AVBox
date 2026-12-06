package com.github.avbox.desktop.page

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.avbox.desktop.data.DesktopSubtitles
import com.github.avbox.osc.ui.components.AVBoxAlertDialog
import kotlinx.coroutines.launch

/**
 * 在线字幕搜索：按片名搜索 assrt，进入字幕包后选择具体文件。
 *
 * 选中文件后回调 [onPick]，由播放器负责下载并 `sub-add`。
 */
@Composable
fun DesktopSubtitleSearchDialog(
    initialQuery: String,
    panelWidth: Dp = 560.dp,
    onPick: (DesktopSubtitles.SubtitleFile) -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf(initialQuery.substringBefore("·").trim()) }
    var searching by remember { mutableStateOf(false) }
    var loadingFiles by remember { mutableStateOf(false) }
    var searched by remember { mutableStateOf(false) }
    var releases by remember { mutableStateOf<List<DesktopSubtitles.Release>>(emptyList()) }
    var files by remember { mutableStateOf<List<DesktopSubtitles.SubtitleFile>>(emptyList()) }
    var active by remember { mutableStateOf<DesktopSubtitles.Release?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    fun doSearch() {
        val word = query.trim()
        if (word.isEmpty() || searching) return
        searching = true
        error = null
        scope.launch {
            val result = runCatching { DesktopSubtitles.search(word) }
            searching = false
            searched = true
            result.onSuccess { releases = it }
                .onFailure { error = "搜索失败：" + (it.message ?: "网络错误") }
        }
    }

    fun openRelease(release: DesktopSubtitles.Release) {
        if (loadingFiles) return
        loadingFiles = true
        error = null
        active = release
        files = emptyList()
        scope.launch {
            val result = runCatching { DesktopSubtitles.files(release) }
            loadingFiles = false
            result.onSuccess { files = it }
                .onFailure { error = "读取字幕包失败：" + (it.message ?: "网络错误") }
        }
    }

    LaunchedEffect(Unit) {
        if (query.isNotBlank()) doSearch()
    }

    AVBoxAlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.width(panelWidth),
        title = { Text(if (active == null) "在线字幕搜索" else "选择字幕文件") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (active == null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            singleLine = true,
                            label = { Text("片名") },
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(8.dp))
                        Button(
                            onClick = { doSearch() },
                            enabled = !searching && query.isNotBlank(),
                        ) { Text("搜索") }
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = {
                            active = null
                            files = emptyList()
                            error = null
                        }) { Text("返回") }
                        Text(
                            text = active?.name.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).padding(start = 6.dp),
                        )
                    }
                }

                if (searching || loadingFiles) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                error?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }

                Box(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    if (active == null) {
                        if (releases.isEmpty()) {
                            if (searched && !searching) {
                                HintText("没有找到字幕，换个片名试试")
                            }
                        } else {
                            Column {
                                releases.forEach { release ->
                                    TextButton(
                                        onClick = { openRelease(release) },
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Text(
                                            text = release.name,
                                            style = MaterialTheme.typography.bodySmall,
                                            textAlign = TextAlign.Start,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                        if (files.isEmpty()) {
                            if (!loadingFiles) HintText("该字幕包没有可下载的字幕文件")
                        } else {
                            Column {
                                files.forEach { file ->
                                    TextButton(
                                        onClick = { onPick(file) },
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Text(
                                            text = file.name,
                                            style = MaterialTheme.typography.bodySmall,
                                            textAlign = TextAlign.Start,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭") }
        },
    )
}

@Composable
private fun HintText(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(vertical = 12.dp),
    )
}
