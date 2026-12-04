package com.github.avbox.desktop.page

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState

/**
 * 桌面画中画窗口：独立浮层窗口，承载播放器画面（或任意 Composable）。
 *
 * 上游 DesktopPipWindow 里还带一套 DesktopPipContent（进度条/手势/字幕）；这套依赖桌面播放器
 * 控制器，等 libmpv 播放器整体接入后由调用方把内容填进 [content]。
 * 这里只负责窗口壳：置顶、无边框、悬浮位置、关闭/还原回调。
 */
@Composable
fun DesktopPipWindow(
    visible: Boolean,
    onClose: () -> Unit,
    onRestore: () -> Unit = {},
    title: String = "画中画",
    content: @Composable () -> Unit,
) {
    if (!visible) return
    val state = rememberWindowState(width = 420.dp, height = 260.dp, position = WindowPosition(Alignment.BottomEnd))
    var alwaysOnTop by remember { mutableStateOf(true) }

    Window(
        onCloseRequest = onClose,
        title = title,
        state = state,
        alwaysOnTop = alwaysOnTop,
        undecorated = false,
    ) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            content()
            Row(
                Modifier.fillMaxWidth().padding(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f))
                IconButton(onClick = { alwaysOnTop = !alwaysOnTop }) {
                    Icon(
                        Icons.Filled.OpenInFull,
                        contentDescription = "切换置顶",
                        tint = if (alwaysOnTop) MaterialTheme.colorScheme.primary else Color.White,
                        modifier = Modifier.size(18.dp),
                    )
                }
                IconButton(onClick = onRestore) {
                    Icon(
                        Icons.Filled.OpenInFull,
                        contentDescription = "还原到主窗口",
                        tint = Color.White,
                        modifier = Modifier.size(18.dp),
                    )
                }
                IconButton(onClick = onClose) {
                    Icon(Icons.Filled.Close, contentDescription = "关闭", tint = Color.White, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}
