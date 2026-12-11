package com.github.avbox.desktop.page

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.avbox.desktop.data.DesktopConfigRepository
import com.github.avbox.desktop.data.DesktopSourceClient
import com.github.avbox.osc.bean.SourceBean
import com.github.avbox.osc.ui.components.AppTopBarScaffold
import com.github.avbox.osc.ui.components.TopBarActionBox
import com.github.avbox.osc.ui.platform.PlatformToast
import com.github.avbox.osc.util.KV
import com.github.avbox.ui.resources.Res
import com.github.avbox.ui.resources.common_back
import com.github.avbox.ui.resources.ic_arrow_left
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource
import java.io.File
import java.util.Locale

/**
 * 本地文件夹作为源：选择目录后递归列出视频文件，点击直接用 mpv 播放。
 *
 * 目录记录在 KV，下次进入自动恢复；列表同时作为播放器选集，支持 N/B 切换上一集/下一集。
 */
@Composable
fun DesktopLocalPage(
    repo: DesktopConfigRepository,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val client = remember { DesktopSourceClient(globalJar = { repo.spiderJar }, pySource = { com.github.avbox.desktop.data.DesktopPyBridge.get() }, configUrl = { repo.apiUrl }) }
    var folder by remember { mutableStateOf(KV.get(KEY_FOLDER, "")) }
    var files by remember { mutableStateOf<List<File>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }

    fun pickFolder() {
        scope.launch {
            val chosen = withContext(Dispatchers.IO) { chooseDirectory() } ?: return@launch
            folder = chosen.absolutePath
            KV.put(KEY_FOLDER, folder)
        }
    }

    LaunchedEffect(folder) {
        if (folder.isBlank()) {
            files = emptyList()
            return@LaunchedEffect
        }
        loading = true
        files = withContext(Dispatchers.IO) { scanVideos(File(folder)) }
        loading = false
    }

    AppTopBarScaffold(
        titleContent = {
            Text(
                text = "本地文件",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        },
        navigationIcon = {
            TopBarActionBox(Res.drawable.ic_arrow_left, stringResource(Res.string.common_back), onBack)
        },
        actions = {
            TextButton(onClick = { pickFolder() }) { Text("选择文件夹") }
        },
    ) { topPad, _ ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(top = topPad)
                .padding(horizontal = 16.dp),
        ) {
            Text(
                text = if (folder.isBlank()) "尚未选择文件夹" else folder,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(vertical = 8.dp),
            )
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    loading -> Text(
                        text = "正在扫描…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.align(Alignment.Center),
                    )

                    folder.isBlank() -> Column(
                        modifier = Modifier.align(Alignment.Center),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "选择一个包含视频的文件夹",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        TextButton(onClick = { pickFolder() }) { Text("选择文件夹") }
                    }

                    files.isEmpty() -> Text(
                        text = "该文件夹下没有找到视频文件",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.align(Alignment.Center),
                    )

                    else -> {
                        val episodes = files.map { it.nameWithoutExtension to it.absolutePath }
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            itemsIndexed(files, key = { _, file -> file.absolutePath }) { index, file ->
                                LocalFileRow(file) {
                                    DesktopPlayerLauncher.open(
                                        PlayerLaunch(
                                            url = file.absolutePath,
                                            title = file.nameWithoutExtension,
                                            episodes = episodes,
                                            index = index,
                                            client = client,
                                            source = SourceBean(),
                                            playFlag = null,
                                            localFile = true,
                                        ),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LocalFileRow(file: File, onClick: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = file.name,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = formatSize(file.length()),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            TextButton(onClick = onClick) { Text("播放") }
        }
    }
}

private const val KEY_FOLDER = "desktop_local_folder"
private const val MAX_FILES = 3000

private val VIDEO_EXTENSIONS = setOf(
    "mp4", "mkv", "avi", "ts", "flv", "mov", "wmv", "webm", "m4v", "rmvb", "mpg", "mpeg", "m2ts",
)

private fun scanVideos(root: File): List<File> {
    if (!root.isDirectory) return emptyList()
    return runCatching {
        root.walkTopDown()
            .onEnter { !it.name.startsWith(".") }
            .filter { it.isFile && it.extension.lowercase(Locale.ROOT) in VIDEO_EXTENSIONS }
            .take(MAX_FILES)
            .sortedBy { it.absolutePath.lowercase(Locale.ROOT) }
            .toList()
    }.getOrDefault(emptyList())
}

private fun chooseDirectory(): File? {
    var selected: File? = null
    runCatching {
        javax.swing.SwingUtilities.invokeAndWait {
            val chooser = javax.swing.JFileChooser().apply {
                fileSelectionMode = javax.swing.JFileChooser.DIRECTORIES_ONLY
                isAcceptAllFileFilterUsed = false
                dialogTitle = "选择本地视频文件夹"
            }
            if (chooser.showOpenDialog(null) == javax.swing.JFileChooser.APPROVE_OPTION) {
                selected = chooser.selectedFile
            }
        }
    }.onFailure {
        PlatformToast.show("打开文件夹选择器失败")
    }
    return selected
}

private fun formatSize(bytes: Long): String = when {
    bytes >= 1024L * 1024 * 1024 -> String.format(Locale.US, "%.2f GB", bytes / 1073741824.0)
    bytes >= 1024L * 1024 -> String.format(Locale.US, "%.1f MB", bytes / 1048576.0)
    bytes >= 1024 -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
    else -> "$bytes B"
}
