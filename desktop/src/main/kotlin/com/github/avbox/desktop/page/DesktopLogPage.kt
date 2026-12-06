package com.github.avbox.desktop.page

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.util.AppLog
import java.io.File

/**
 * 桌面日志页：轮询 `~/.avbox/log/avbox.log`，自动滚动到末尾。
 * 与上游桌面版的 DesktopLogPage 同职责；线上排障比控制台直观。
 */
@Composable
fun DesktopLogPage(modifier: Modifier = Modifier, onBack: (() -> Unit)? = null) {
    val logFile = remember { File(AppLog.sink.logDirectory() ?: File(System.getProperty("user.home"), ".avbox/log"), "avbox.log") }
    var lines by remember { mutableStateOf<List<String>>(emptyList()) }
    var fileSize by remember { mutableIntStateOf(-1) }
    val listState = rememberLazyListState()
    var followTail by remember { mutableStateOf(true) }

    LaunchedEffect(Unit) {
        while (true) {
            val size = if (logFile.exists()) logFile.length().toInt() else 0
            if (size != fileSize) {
                fileSize = size
                lines = runCatching { logFile.readLines() }.getOrDefault(emptyList())
                if (followTail && lines.isNotEmpty()) {
                    listState.scrollToItem(lines.size - 1)
                }
            }
            withFrameNanos { }
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (onBack != null) {
                // 日志页不依赖外层 Scaffold：返回入口固定在本页头部，避免顶栏被隐藏后回不去
                TextButton(onClick = onBack) { Text("返回") }
            }
            Text(
                "日志：" + logFile.absolutePath + "（" + lines.size + " 行）",
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            TextButton(onClick = { followTail = !followTail }) {
                Text(if (followTail) "跟随末尾" else "已暂停跟随")
            }
        }
        HorizontalDivider()
        LazyColumn(
            modifier = Modifier.fillMaxSize().background(Color.Transparent).padding(horizontal = 12.dp),
            state = listState,
        ) {
            items(lines) { line ->
                Text(
                    line,
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = when {
                        line.contains("/E:") -> MaterialTheme.colorScheme.error
                        line.contains("/W:") -> Color(0xFFB8860B)
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                )
            }
        }
    }
}
