package com.github.avbox.desktop.page

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.github.avbox.desktop.player.MpvKernelPlayer
import com.github.avbox.osc.player.core.PlayState
import kotlinx.coroutines.delay
import java.awt.Canvas
import java.awt.Desktop
import java.net.URI

/**
 * 桌面端播放页：[MpvKernelPlayer] 通过 `--wid` 嵌入一个 AWT [Canvas] 的原生窗口句柄，
 * 视频画在原生层；Compose 只负责下方控制条（进度/暂停/倍速/选集）。
 *
 * 需要 JVM 参数（打包产物由构建脚本写进 AVBox.cfg；gradle run 用 JDK_JAVA_OPTIONS 注入）：
 *   --add-opens=java.desktop/java.awt=ALL-UNNAMED
 *   --add-opens=java.desktop/sun.awt.windows=ALL-UNNAMED
 */
@Composable
fun DesktopPlayerPage(
    url: String,
    title: String,
    episodes: List<Pair<String, String>>,
    initialIndex: Int,
    onClose: () -> Unit,
) {
    val player = remember { MpvKernelPlayer() }
    var currentIndex by remember { mutableIntStateOf(initialIndex.coerceAtLeast(0)) }
    val currentUrl = episodes.getOrNull(currentIndex)?.second?.takeIf { it.isNotEmpty() } ?: url

    val canvas = remember { Canvas() }
    var hwError by remember { mutableStateOf<String?>(null) }
    var started by remember { mutableStateOf(false) }
    var seeking by remember { mutableFloatStateOf(Float.NaN) }
    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }

    val playState by player.stateFlow.collectAsState()

    DisposableEffect(Unit) {
        onDispose { player.release() }
    }

    // 轮询进度（mpv 的 duration 由事件线程写入，Compose 只能靠轮询拿到）
    LaunchedEffect(currentUrl) {
        while (true) {
            position = player.currentPosition
            duration = player.duration
            delay(500)
        }
    }

    // 等 Canvas 挂上原生 peer 拿 HWND → 初始化 mpv → 播放；换集时只 loadfile
    LaunchedEffect(currentUrl) {
        if (!started) {
            var hwnd = 0L
            for (i in 0 until 100) {
                hwnd = hwndOf(canvas)
                if (hwnd != 0L) break
                delay(100)
            }
            if (hwnd == 0L) {
                hwError =
                    "无法获取视频窗口句柄（检查 JVM 参数 --add-opens java.desktop/{java.awt,sun.awt.windows}）"
                return@LaunchedEffect
            }
            player.setWindowHandle(hwnd)
            player.initPlayer()
            if (!player.handleCreated) {
                hwError = "libmpv 初始化失败（确认 libmpv-2.dll 与 AVBox.exe 同目录）"
                return@LaunchedEffect
            }
            started = true
        }
        player.setDataSource(currentUrl, null)
        player.prepareAsync()
        player.start()
    }

    Column(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        // 视频区（mpv 画在原生 hwnd 上）
        Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
            SwingPanel(factory = { canvas }, modifier = Modifier.fillMaxSize())
            if (playState == PlayState.PREPARING || playState == PlayState.BUFFERING) {
                CircularProgressIndicator(
                    strokeWidth = 3.dp,
                    modifier = Modifier.align(Alignment.Center).height(36.dp),
                )
            }
            val err = hwError
            if (err != null) {
                Surface(
                    modifier = Modifier.align(Alignment.Center).padding(24.dp),
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(err, color = MaterialTheme.colorScheme.error)
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedButton(onClick = {
                                runCatching { Desktop.getDesktop().browse(URI(currentUrl)) }
                            }) { Text("用系统浏览器播放") }
                            TextButton(onClick = onClose) { Text("返回") }
                        }
                    }
                }
            }
        }

        // 选集
        if (episodes.size > 1) {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            ) {
                items(episodes.size) { index ->
                    FilterChip(
                        selected = index == currentIndex,
                        onClick = { currentIndex = index },
                        label = { Text(episodes[index].first.ifEmpty { "第" + (index + 1) + "集" }) },
                    )
                }
            }
        }

        // 控制条
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
            val maxLen = if (duration > 0) duration.toFloat() else 1f
            Slider(
                value = if (seeking.isNaN()) position.toFloat().coerceIn(0f, maxLen) else seeking,
                valueRange = 0f..maxLen,
                onValueChange = { seeking = it },
                onValueChangeFinished = {
                    if (!seeking.isNaN()) player.seekTo(seeking.toLong())
                    seeking = Float.NaN
                },
                enabled = started && hwError == null && duration > 0,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                TextButton(onClick = onClose) { Text("← 返回") }
                Text(
                    title,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White,
                    maxLines = 1,
                )
                Text(formatTime(position) + " / " + formatTime(duration), color = Color.White)
                OutlinedButton(
                    onClick = { if (player.isPlaying) player.pause() else player.start() },
                    enabled = started && hwError == null,
                ) {
                    Text(if (playState == PlayState.PLAYING || playState == PlayState.BUFFERING) "暂停" else "播放")
                }
                OutlinedButton(
                    onClick = {
                        val next = when (player.speed) {
                            1.0f -> 1.25f
                            1.25f -> 1.5f
                            1.5f -> 2.0f
                            else -> 1.0f
                        }
                        player.setSpeed(next)
                    },
                    enabled = started && hwError == null,
                ) { Text(player.speed.toString() + "x") }
            }
        }
    }
}

/** AWT Canvas → 原生窗口句柄（Windows 上 peer 是 WComponentPeer，getHwnd 返回 HWND）。 */
private fun hwndOf(component: Canvas): Long = try {
    val peerField = java.awt.Component::class.java.getDeclaredField("peer")
    peerField.isAccessible = true
    val peer = peerField.get(component) ?: return 0L
    val method = peer.javaClass.methods.firstOrNull { it.name == "getHwnd" && it.parameterCount == 0 }
        ?: return 0L
    (method.invoke(peer) as? Number)?.toLong() ?: 0L
} catch (t: Throwable) {
    0L
}

private fun formatTime(ms: Long): String {
    val total = ms / 1000
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}
