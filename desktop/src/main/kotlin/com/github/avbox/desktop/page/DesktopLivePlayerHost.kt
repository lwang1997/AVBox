package com.github.avbox.desktop.page

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.avbox.desktop.DesktopWindowHost
import com.github.avbox.desktop.data.DesktopProxy
import com.github.avbox.desktop.player.DesktopMpvPlayer
import com.github.avbox.desktop.player.MpvFrameSink
import com.github.avbox.desktop.player.MpvKernelListener
import com.github.avbox.desktop.player.MpvLibrary
import com.github.avbox.desktop.player.MpvRenderHost
import com.github.avbox.desktop.player.MpvSnapshot
import com.github.avbox.osc.util.AppLog
import com.github.avbox.ui.resources.Res
import com.github.avbox.ui.resources.live_line_index
import com.github.avbox.ui.resources.player_ic_fullscreen
import com.github.avbox.ui.resources.player_ic_play
import com.github.avbox.ui.resources.player_ic_volume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

/**
 * 直播页内嵌播放器（单内核 + 页内全屏）。
 *
 * 与 [DesktopPlayerPage] 的区别：直播只吃直链，不走站点 play 解析、弹幕、选集与进度记忆；
 * 内核在直播页存活期间只创建一次，切台只 `loadfile`（不重建 mpv / GL 上下文），避免
 * 旧版「点频道弹独立窗口」的割裂感。全屏走 [DesktopWindowHost] 窗口级切换，布局层
 * 由 [DesktopLivePage] 按 `fullscreen` 状态把本组件铺满。
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun DesktopLivePlayerHost(
    playing: DesktopLivePlaying,
    onToggleFullscreen: () -> Unit,
    onExitFullscreen: () -> Unit,
    onNextSource: () -> Unit,
    fullscreen: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val sink = remember { MpvFrameSink() }
    var playerRef by remember { mutableStateOf<DesktopMpvPlayer?>(null) }
    var renderHost by remember { mutableStateOf<MpvRenderHost?>(null) }
    var playerOpening by remember { mutableStateOf(true) }
    var frameTick by remember { mutableIntStateOf(0) }
    var hasFrame by remember { mutableStateOf(false) }
    var displaySize by remember { mutableStateOf(IntSize.Zero) }
    var snapshot by remember { mutableStateOf<MpvSnapshot?>(null) }
    var renderFailed by remember { mutableStateOf(false) }
    var volume by remember { mutableIntStateOf(100) }
    var muted by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val startedAt = System.currentTimeMillis()
        val created = withContext(Dispatchers.IO) {
            runCatching {
                DesktopMpvPlayer.open(object : MpvKernelListener {
                    override fun onTick(s: MpvSnapshot) {
                        snapshot = s
                    }

                    override fun onShutdown() {
                        if (!renderFailed) renderFailed = true
                    }
                })
            }.onFailure { AppLog.e(TAG, "live mpv open failed", it) }.getOrNull()
        }
        if (!isActive) {
            created?.close()
            return@LaunchedEffect
        }
        playerRef = created
        playerOpening = false
        AppLog.i("echo-desktop live mpv kernel ready in " + (System.currentTimeMillis() - startedAt) + "ms")
    }

    DisposableEffect(Unit) {
        onDispose {
            renderHost?.close()
            playerRef?.close()
        }
    }

    LaunchedEffect(playerRef) {
        val p = playerRef ?: return@LaunchedEffect
        withFrameNanos { }
        withFrameNanos { }
        val host = runCatching { p.createRenderHost(sink) }
            .onFailure { AppLog.e(TAG, "live render host failed", it) }.getOrNull()
        renderHost = host
        renderFailed = host == null
        host?.onFatal = {
            renderFailed = true
            runCatching { p.stop() }
        }
    }

    LaunchedEffect(Unit) {
        sink.onFrameReady = {
            frameTick++
            if (!hasFrame) hasFrame = true
        }
    }

    // 切台只 loadfile：内核 / GL 上下文全程复用（generation 保证同频道同线路再点也重载）
    LaunchedEffect(playerRef, playing.url, playing.generation) {
        val p = playerRef ?: return@LaunchedEffect
        if (playing.url.isBlank()) return@LaunchedEffect
        hasFrame = false
        renderFailed = false
        runCatching { p.stop() }
        sink.invalidate()
        val isHls = playing.url.contains("m3u8", ignoreCase = true)
        runCatching {
            p.load(playing.url, playing.headers, hls = isHls, httpProxy = DesktopProxy.mpvProxy())
        }.onFailure { AppLog.e(TAG, "live load failed", it) }
    }

    LaunchedEffect(displaySize, snapshot?.width, snapshot?.height) {
        if (displaySize.width > 0 && displaySize.height > 0) {
            sink.requestSurface(
                displaySize.width,
                displaySize.height,
                snapshot?.width ?: 0,
                snapshot?.height ?: 0,
            )
        }
    }

    val player = playerRef
    val title = playing.channel?.channelName.orEmpty().ifBlank { "直播" }
    val titleMaxWidth = 260.dp
    val lineCount = playing.channel?.channelUrls?.count { it.isNotBlank() } ?: 0
    Column(modifier = modifier) {
        // 画面区：预览固定 16:9；全屏时填满窗口（视频在 drawWithContent 里按原始比例居中 letterbox）
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .let { if (fullscreen) it.weight(1f, fill = true) else it.aspectRatio(16f / 9f) }
                .background(Color.Black)
                .onSizeChanged { displaySize = it }
                .drawWithContent {
                    val tick = frameTick
                    if (tick > 0) {
                        val frame = sink.pull()
                        if (frame != null && frame.width > 0 && frame.height > 0) {
                            val scale = minOf(size.width / frame.width, size.height / frame.height)
                            val w = (frame.width * scale).roundToInt().coerceAtLeast(1)
                            val h = (frame.height * scale).roundToInt().coerceAtLeast(1)
                            drawImage(
                                image = frame,
                                dstOffset = IntOffset(
                                    ((size.width - w) / 2f).roundToInt(),
                                    ((size.height - h) / 2f).roundToInt(),
                                ),
                                dstSize = IntSize(w, h),
                            )
                        }
                    }
                    drawContent()
                }
                .focusable()
                .onKeyEvent { event: KeyEvent ->
                    if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                    when (event.key) {
                        Key.Escape -> {
                            onExitFullscreen()
                            true
                        }
                        Key.Spacebar -> {
                            player?.let {
                                val next = !(snapshot?.paused ?: false)
                                it.setPaused(next)
                            }
                            true
                        }
                        else -> false
                    }
                },
        ) {
            if (!hasFrame) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    if (playerOpening) {
                        CircularProgressIndicator(color = Color.White)
                    } else {
                        Text(
                            text = if (renderFailed || player == null) "播放器不可用" else "AVBox",
                            color = Color.White.copy(alpha = 0.35f),
                            style = MaterialTheme.typography.headlineSmall,
                        )
                        if (renderFailed || player == null) {
                            Text(
                                text = "直播流加载中…",
                                color = Color.White.copy(alpha = 0.5f),
                                fontSize = 12.sp,
                                modifier = Modifier.padding(top = 40.dp),
                            )
                        }
                    }
                }
            }
            // 顶部信息条：标题 + 分辨率（半透明，不挡画面）
            Surface(
                modifier = Modifier.align(Alignment.TopStart).padding(10.dp),
                shape = RoundedCornerShape(6.dp),
                color = Color.Black.copy(alpha = 0.45f),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = title,
                        color = Color.White,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = titleMaxWidth),
                    )
                    val s = snapshot
                    if (s != null && s.width > 0) {
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = s.width.toString() + "×" + s.height.toString(),
                            color = Color.White.copy(alpha = 0.7f),
                            fontSize = 11.sp,
                        )
                    }
                    if (s?.pausedForCache == true) {
                        Spacer(Modifier.width(8.dp))
                        CircularProgressIndicator(
                            modifier = Modifier.size(12.dp),
                            strokeWidth = 2.dp,
                            color = Color.White,
                        )
                    }
                }
            }
        }
        // 控制条：画面下方独立一条，不悬浮在视频上（不遮字幕）
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = {
                    player?.let { it.setPaused(!(snapshot?.paused ?: false)) }
                }) {
                    Icon(
                        painter = painterResource(Res.drawable.player_ic_play),
                        contentDescription = "播放/暂停",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(20.dp),
                    )
                }
                // 线路切换：与手机端一致，点一下循环到下一条线路（多线路才显示）
                if (lineCount > 1) {
                    androidx.compose.material3.TextButton(
                        onClick = onNextSource,
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(
                            horizontal = 8.dp, vertical = 2.dp,
                        ),
                    ) {
                        Text(
                            text = stringResource(
                                Res.string.live_line_index,
                                (playing.sourceIndex + 1).coerceAtMost(lineCount),
                                lineCount,
                            ),
                            color = MaterialTheme.colorScheme.onSurface,
                            fontSize = 12.sp,
                        )
                    }
                }
                IconButton(onClick = {
                    val next = !muted
                    muted = next
                    player?.setMuted(next)
                }) {
                    Icon(
                        painter = painterResource(Res.drawable.player_ic_volume),
                        contentDescription = "静音",
                        tint = if (muted) {
                            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f)
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        modifier = Modifier.size(20.dp),
                    )
                }
                Text(
                    text = volume.toString(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 11.sp,
                )
                Spacer(Modifier.width(4.dp))
                androidx.compose.material3.Slider(
                    value = volume.toFloat(),
                    onValueChange = { v ->
                        val next = v.roundToInt().coerceIn(0, 150)
                        volume = next
                        player?.setVolume(next)
                        if (muted && next > 0) {
                            muted = false
                            player?.setMuted(false)
                        }
                    },
                    valueRange = 0f..150f,
                    modifier = Modifier.width(90.dp),
                )
                Spacer(Modifier.width(6.dp))
                IconButton(onClick = onToggleFullscreen) {
                    Icon(
                        painter = painterResource(Res.drawable.player_ic_fullscreen),
                        contentDescription = "全屏",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}

private const val TAG = "echo-desktop live-player"
