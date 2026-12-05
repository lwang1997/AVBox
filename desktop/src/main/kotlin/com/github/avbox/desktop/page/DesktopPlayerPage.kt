package com.github.avbox.desktop.page

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBackIosNew
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import com.github.avbox.desktop.data.DesktopSourceClient
import com.github.avbox.desktop.player.DesktopMpvPlayer
import com.github.avbox.desktop.player.MpvFrameSink
import com.github.avbox.desktop.player.MpvKernelListener
import com.github.avbox.desktop.player.MpvLibrary
import com.github.avbox.desktop.player.MpvRenderHost
import com.github.avbox.desktop.player.MpvSnapshot
import com.github.avbox.osc.bean.SourceBean
import java.awt.Desktop
import java.net.URI

/**
 * 桌面端播放页：画面经 [MpvFrameSink]（mpv software render → Skia 位图）直接
 * 以 Compose [Image] 显示，控制条为悬浮 overlay。
 * 与上游桌面版同一渲染链路，不再用 `--wid` 嵌 HWND（避免白屏）。
 */
@Composable
fun DesktopPlayerPage(
    client: DesktopSourceClient,
    source: SourceBean,
    playFlag: String?,
    url: String,
    title: String,
    episodes: List<Pair<String, String>>,
    initialIndex: Int,
    onClose: () -> Unit,
) {
    val sink = remember { MpvFrameSink() }
    val openErrorHolder = remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    val tickHolder = remember { TickHolder() }
    val endFileHolder = remember { EndFileHolder() }
    val player = remember {
        DesktopMpvPlayer.open(
            listener = object : MpvKernelListener {
                override fun onTick(snapshot: MpvSnapshot) {
                    tickHolder.onTick?.invoke(snapshot)
                }

                override fun onEndFile(reason: Int, error: Int) {
                    if (reason == MpvLibrary.END_FILE_REASON_ERROR) {
                        endFileHolder.onEnd?.invoke(error)
                    }
                }

                override fun onShutdown() {
                    if (openErrorHolder.value == null) openErrorHolder.value = "mpv 内核已退出"
                }
            },
        )
    }

    var currentIndex by remember { mutableIntStateOf(initialIndex.coerceAtLeast(0)) }
    val currentUrl = episodes.getOrNull(currentIndex)?.second?.takeIf { it.isNotEmpty() } ?: url

    // 渲染状态
    var frameTick by remember { mutableIntStateOf(0) }
    var displaySize by remember { mutableStateOf(IntSize.Zero) }
    var snapshot by remember { mutableStateOf<MpvSnapshot?>(null) }
    var renderHost by remember { mutableStateOf<MpvRenderHost?>(null) }
    var renderFailed by remember { mutableStateOf(false) }

    // UI 状态
    var controlsVisible by remember { mutableStateOf(true) }
    var seeking by remember { mutableFloatStateOf(Float.NaN) }
    var volumeVisible by remember { mutableStateOf(false) }
    var resolving by remember { mutableStateOf(false) }
    var resolveError by remember { mutableStateOf<String?>(null) }
    var playbackError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        endFileHolder.onEnd = { playbackError = "播放失败（mpv error " + it + "），可换线路/换集重试" }
    }

    val videoWidth = snapshot?.width ?: 0
    val videoHeight = snapshot?.height ?: 0

    DisposableEffect(Unit) {
        onDispose {
            renderHost?.close()
            player?.close()
        }
    }

    // 启动 sw 渲染循环（对齐上游 PlaybackSession.ensureKernel：kernel.createRenderHost + invalidateFrame）
    LaunchedEffect(player) {
        if (player != null) {
            renderHost = player.createRenderHost(sink)
            renderFailed = renderHost == null
        }
    }

    // 帧就绪 → 驱动 recompose → pull 最新帧
    LaunchedEffect(Unit) {
        sink.onFrameReady = { frameTick++ }
        tickHolder.onTick = { snapshot = it }
    }

    // 按显示区与视频尺寸请求渲染面
    LaunchedEffect(displaySize, videoWidth, videoHeight) {
        if (displaySize.width > 0 && displaySize.height > 0) {
            sink.requestSurface(displaySize.width, displaySize.height, videoWidth, videoHeight)
        }
    }

    // 换集：invalidate 旧帧 → 站点 play 接口解析真实直链 → loadfile
    LaunchedEffect(player, currentUrl) {
        val p = player ?: return@LaunchedEffect
        sink.invalidate()
        resolveError = null
        playbackError = null
        resolving = true
        when (val outcome = client.play(source, currentUrl, playFlag)) {
            is com.github.avbox.desktop.data.DesktopSourceClient.Outcome.Ok -> {
                p.load(outcome.value.url, outcome.value.headers, hls = outcome.value.isHls)
            }
            is com.github.avbox.desktop.data.DesktopSourceClient.Outcome.Err -> {
                resolveError = outcome.message
            }
        }
        resolving = false
    }

    // 控制条自动隐藏
    LaunchedEffect(controlsVisible) {
        if (controlsVisible) {
            kotlinx.coroutines.delay(CONTROLS_AUTO_HIDE_MS)
            controlsVisible = false
        }
    }

    // 键盘快捷键
    fun keyboardAction(key: Key): Boolean = when (key) {
        Key.Spacebar -> {
            player?.setPaused(!(snapshot?.paused ?: false))
            controlsVisible = true
            true
        }
        Key.DirectionLeft -> {
            player?.seekTo((snapshot?.positionMs ?: 0L) - SEEK_STEP_MS)
            controlsVisible = true
            true
        }
        Key.DirectionRight -> {
            player?.seekTo((snapshot?.positionMs ?: 0L) + SEEK_STEP_MS)
            controlsVisible = true
            true
        }
        Key.Escape -> {
            onClose()
            true
        }
        else -> false
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            // 视频帧：绘制阶段读 frameTick 驱动重绘 + drawImage（对齐上游 VideoLayer；
            // 组合阶段 pull 返回同一 ImageBitmap 实例，Compose 不会重绘 —— 只出第一帧的根因）
            .drawWithContent {
                val tick = frameTick
                if (tick > 0) {
                    val frame = sink.pull()
                    if (frame != null && frame.width > 0 && frame.height > 0) {
                        val scale = minOf(size.width / frame.width, size.height / frame.height)
                        val w = (frame.width * scale).roundToInt().coerceAtLeast(1)
                        val h = (frame.height * scale).roundToInt().coerceAtLeast(1)
                        val dx = ((size.width - w) / 2f).roundToInt()
                        val dy = ((size.height - h) / 2f).roundToInt()
                        drawImage(
                            image = frame,
                            dstOffset = IntOffset(dx, dy),
                            dstSize = IntSize(w, h),
                        )
                    }
                }
                drawContent()
            }
            .onSizeChanged { displaySize = it }
            .onKeyEvent { event ->
                if (event.type == KeyEventType.KeyUp) {
                    keyboardAction(event.key)
                } else {
                    false
                }
            }
            .focusable()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) {
                controlsVisible = !controlsVisible
            },
    ) {
        // 收到过帧前显示占位（frameTick 是 snapshot state，组合阶段读取驱动占位切换）
        if (frameTick == 0) {
            Text(
                "AVBox",
                color = Color(0x22FFFFFF),
                style = MaterialTheme.typography.displayLarge,
                modifier = Modifier.align(Alignment.Center),
            )
        }

        if (snapshot?.pausedForCache == true) {
            CircularProgressIndicator(
                strokeWidth = 3.dp,
                color = Color.White,
                modifier = Modifier.align(Alignment.Center).size(40.dp),
            )
        }

        // 解析/播放失败
        val openError = openErrorHolder.value
        val failMessage = resolveError ?: playbackError ?: openError
        if (player == null || renderFailed || failMessage != null) {
            PlayerErrorCard(
                message = failMessage
                    ?: if (player == null) "libmpv-2.dll 未找到（应与 AVBox.exe 同目录）"
                    else "视频渲染上下文创建失败（mpv_render_context_create）",
                url = currentUrl,
                onClose = onClose,
            )
            return@Box
        }

        if (resolving) {
            CircularProgressIndicator(
                strokeWidth = 3.dp,
                color = Color.White,
                modifier = Modifier.align(Alignment.Center).size(40.dp),
            )
        }

        // 悬浮控制层
        AnimatedVisibility(
            visible = controlsVisible,
            enter = androidx.compose.animation.fadeIn(),
            exit = androidx.compose.animation.fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            PlayerControls(
                title = title,
                episodes = episodes,
                currentIndex = currentIndex,
                snapshot = snapshot,
                seeking = seeking,
                volumeVisible = volumeVisible,
                onSelectEpisode = {
                    currentIndex = it
                    seeking = Float.NaN
                },
                onSeek = { value ->
                    seeking = value
                    player.seekTo(value.toLong())
                },
                onSeekFinished = { seeking = Float.NaN },
                onPlayPause = {
                    player.setPaused(!(snapshot?.paused ?: false))
                    controlsVisible = true
                },
                onSeekBack = { player.seekTo((snapshot?.positionMs ?: 0L) - SEEK_STEP_MS) },
                onSeekForward = { player.seekTo((snapshot?.positionMs ?: 0L) + SEEK_STEP_MS) },
                onSpeed = { player.setSpeed(it) },
                onVolume = { player.setVolume(it) },
                onVolumeVisible = { volumeVisible = it },
                onClose = onClose,
            )
        }
    }
}

/** 播放失败卡片：提示 + 系统浏览器兜底。 */
@Composable
private fun PlayerErrorCard(message: String, url: String, onClose: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.padding(24.dp),
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("无法播放", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.error)
            Text(message, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = {
                    runCatching { Desktop.getDesktop().browse(URI(url)) }
                }) { Text("用系统浏览器播放") }
                TextButton(onClick = onClose) { Text("返回") }
            }
        }
    }
}

/** 底部悬浮控制条。 */
@Composable
private fun PlayerControls(
    title: String,
    episodes: List<Pair<String, String>>,
    currentIndex: Int,
    snapshot: MpvSnapshot?,
    seeking: Float,
    volumeVisible: Boolean,
    onSelectEpisode: (Int) -> Unit,
    onSeek: (Float) -> Unit,
    onSeekFinished: () -> Unit,
    onPlayPause: () -> Unit,
    onSeekBack: () -> Unit,
    onSeekForward: () -> Unit,
    onSpeed: (Float) -> Unit,
    onVolume: (Int) -> Unit,
    onVolumeVisible: (Boolean) -> Unit,
    onClose: () -> Unit,
) {
    val paused = snapshot?.paused ?: true
    val position = snapshot?.positionMs ?: 0L
    val duration = snapshot?.durationMs ?: 0L
    val speed = snapshot?.speed ?: 1.0f
    val volume = snapshot?.volume ?: 100
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Color.Black.copy(alpha = 0.72f),
                RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
            )
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        // 选集行
        if (episodes.size > 1) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(episodes.size) { index ->
                    FilterChip(
                        selected = index == currentIndex,
                        onClick = { onSelectEpisode(index) },
                        label = {
                            Text(
                                episodes[index].first.ifEmpty { "第" + (index + 1) + "集" },
                                maxLines = 1,
                            )
                        },
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
        }

        // 进度条
        val maxLen = if (duration > 0) duration.toFloat() else 1f
        Slider(
            value = if (seeking.isNaN()) position.toFloat().coerceIn(0f, maxLen) else seeking.coerceIn(0f, maxLen),
            valueRange = 0f..maxLen,
            onValueChange = onSeek,
            onValueChangeFinished = onSeekFinished,
            colors = SliderDefaults.colors(
                thumbColor = Color.White,
                activeTrackColor = Color.White,
                inactiveTrackColor = Color.White.copy(alpha = 0.28f),
            ),
            modifier = Modifier.fillMaxWidth().height(24.dp),
        )

        // 控制行
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            IconButton(onClick = onClose) {
                Icon(Icons.Filled.ArrowBackIosNew, contentDescription = "返回", tint = Color.White)
            }
            Text(
                title,
                modifier = Modifier.weight(1f),
                color = Color.White,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )

            Text(
                formatTime(position) + " / " + formatTime(duration),
                color = Color.White.copy(alpha = 0.85f),
                style = MaterialTheme.typography.bodySmall,
            )
            IconButton(onClick = onSeekBack) {
                Icon(Icons.Filled.Replay10, contentDescription = "后退 10 秒", tint = Color.White)
            }
            IconButton(onClick = onPlayPause) {
                Icon(
                    if (paused) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                    contentDescription = if (paused) "播放" else "暂停",
                    tint = Color.White,
                )
            }
            IconButton(onClick = onSeekForward) {
                Icon(Icons.Filled.Forward10, contentDescription = "前进 10 秒", tint = Color.White)
            }

            // 音量
            IconButton(onClick = { onVolumeVisible(!volumeVisible) }) {
                Icon(
                    Icons.Filled.VolumeUp,
                    contentDescription = "音量",
                    tint = Color.White,
                )
            }
            if (volumeVisible) {
                Slider(
                    value = volume.toFloat(),
                    valueRange = 0f..150f,
                    onValueChange = { onVolume(it.toInt()) },
                    colors = SliderDefaults.colors(
                        thumbColor = Color.White,
                        activeTrackColor = Color.White,
                        inactiveTrackColor = Color.White.copy(alpha = 0.28f),
                    ),
                    modifier = Modifier.width(120.dp).height(24.dp),
                )
            }

            // 倍速
            OutlinedButton(
                onClick = {
                    val next = when {
                        speed < 1.05f -> 1.25f
                        speed < 1.35f -> 1.5f
                        speed < 1.8f -> 2.0f
                        else -> 1.0f
                    }
                    onSpeed(next)
                },
            ) { Text((if (speed == 1.0f) "倍速" else speed.toString() + "x"), color = Color.White) }
        }
    }
}

private fun formatTime(ms: Long): String {
    val total = ms / 1000
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}

private const val CONTROLS_AUTO_HIDE_MS = 3500L
private const val SEEK_STEP_MS = 10_000L

/** Compose 外部回调的转发槽（listener 在 remember 里创建，无法直接持有 state）。 */
private class TickHolder {
    var onTick: ((MpvSnapshot) -> Unit)? = null
}

/** mpv END_FILE(ERROR) 转发槽。 */
private class EndFileHolder {
    var onEnd: ((Int) -> Unit)? = null
}
