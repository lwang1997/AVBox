package com.github.avbox.desktop.page

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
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
import com.github.avbox.osc.ui.player.OVERLAY_PILL_ALPHA
import com.github.avbox.osc.ui.player.playerDim
import com.github.avbox.osc.ui.player.playerEdgePadding
import com.github.avbox.osc.ui.player.playerPressEffect
import com.github.avbox.osc.ui.player.playerTextSize
import com.github.avbox.osc.util.AppLog
import com.github.avbox.ui.resources.Res
import com.github.avbox.ui.resources.live_line_index
import com.github.avbox.ui.resources.live_on_air
import com.github.avbox.ui.resources.live_please_select_channel
import com.github.avbox.ui.resources.live_replaying
import com.github.avbox.ui.resources.player_ic_fullscreen
import com.github.avbox.ui.resources.player_ic_pause
import com.github.avbox.ui.resources.player_ic_play
import com.github.avbox.ui.resources.player_ic_volume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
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
    val focusRequester = remember { FocusRequester() }
    // 没选频道时不创建 mpv 内核：进页面只读列表，不白占一个解码内核
    val hasChannel = playing.channel != null && playing.url.isNotBlank()

    LaunchedEffect(hasChannel) {
        if (!hasChannel) return@LaunchedEffect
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

    // 换台观测：每路 loadfile 记一条，并记录多久出第一帧；换台黑屏时先看这几行日志
    var reloadSeq by remember { mutableIntStateOf(0) }
    var awaitingFrameSince by remember { mutableStateOf(0L) }

    LaunchedEffect(Unit) {
        sink.onFrameReady = {
            frameTick++
            // invalidate() 也会触发这个回调：只有真拿到可绘制的帧才算「已出画」，
            // 否则换台时加载遮罩会被自己误判掉，只留一片黑。
            // 另外 stop() 之后旧流还会再吐几帧（换台日志里表现为 5~33ms 就「出帧」），
            // 所以刚换台的一小段时间内的帧不算数，避免把上一路的画面当成新频道已出画。
            val frame = sink.pull()
            val settled = awaitingFrameSince <= 0L ||
                System.currentTimeMillis() - awaitingFrameSince >= STALE_FRAME_GUARD_MS
            if (!hasFrame && frame != null && settled) hasFrame = true
            if (awaitingFrameSince > 0L && frame != null && settled) {
                AppLog.i(
                    "echo-desktop live first frame after reload #" + reloadSeq + " in " +
                        (System.currentTimeMillis() - awaitingFrameSince) + "ms",
                )
                awaitingFrameSince = 0L
            }
        }
    }

    // 进全屏后直接拿焦点，Esc / 空格不用先点一下画面
    LaunchedEffect(fullscreen) {
        if (fullscreen) runCatching { focusRequester.requestFocus() }
    }

    // 切台只 loadfile：内核 / GL 上下文全程复用（generation 保证同频道同线路再点也重载）
    LaunchedEffect(playerRef, playing.url, playing.generation) {
        val p = playerRef ?: return@LaunchedEffect
        if (playing.url.isBlank()) return@LaunchedEffect
        hasFrame = false
        renderFailed = false
        reloadSeq++
        awaitingFrameSince = System.currentTimeMillis()
        AppLog.i(
            "echo-desktop live reload #" + reloadSeq + " channel=" +
                playing.channel?.channelName.orEmpty() + " url=" + playing.url,
        )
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
    val edge = playerEdgePadding()
    val lineCount = playing.channel?.channelUrls?.count { it.isNotBlank() } ?: 0

    // 控制层显隐：与点播播放器一致，鼠标停止交互后自动淡出，全屏看片不被遮挡
    var controlsVisible by remember { mutableStateOf(true) }
    var lastInteractionAt by remember { mutableStateOf(System.currentTimeMillis()) }
    fun wake() {
        lastInteractionAt = System.currentTimeMillis()
        if (!controlsVisible) controlsVisible = true
    }
    LaunchedEffect(Unit) {
        while (true) {
            delay(400)
            if (controlsVisible && System.currentTimeMillis() - lastInteractionAt >= CONTROLS_AUTO_HIDE_MS) {
                controlsVisible = false
            }
            // 换台 8 秒还没出帧：记一条，区分「源连不上」和「渲染卡死」
            val awaiting = awaitingFrameSince
            if (awaiting > 0L && System.currentTimeMillis() - awaiting > 8_000L) {
                awaitingFrameSince = 0L
                AppLog.i("echo-desktop live no frame 8s after reload #" + reloadSeq)
            }
        }
    }
    // 切台 / 换线路后重新亮出控制条
    LaunchedEffect(playing.url) { wake() }

    // 画面铺满整个舞台（全屏时即整个窗口），控制层叠在画面上 —— 与点播播放器同一套视觉
    Box(
        modifier = modifier
            .let { if (fullscreen) it.fillMaxSize() else it.aspectRatio(16f / 9f) }
            .background(Color.Black)
            .onSizeChanged { displaySize = it }
            .pointerInput(Unit) {
                detectTapGestures(
                    // 点一下画面拿到焦点：之后空格暂停 / Esc 退出全屏才生效
                    onTap = {
                        runCatching { focusRequester.requestFocus() }
                        wake()
                    },
                    onDoubleTap = { onToggleFullscreen() },
                )
            }
            .pointerInput(Unit) {
                // 只有真实移动才唤醒控制条：合成/重绘补发的 Move 不算交互
                var lastX = Float.NaN
                var lastY = Float.NaN
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.type != PointerEventType.Move) continue
                        val pos = event.changes.firstOrNull()?.position ?: continue
                        if (pos.x != lastX || pos.y != lastY) {
                            lastX = pos.x
                            lastY = pos.y
                            wake()
                        }
                    }
                }
            }
            .focusRequester(focusRequester)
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
                    when {
                        !hasChannel -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = stringResource(Res.string.live_please_select_channel),
                                color = Color.White.copy(alpha = 0.85f),
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                text = "从左侧分组或下方频道列表选择直播频道",
                                color = Color.White.copy(alpha = 0.45f),
                                fontSize = 12.sp,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                        }
                        playerOpening -> CircularProgressIndicator(color = Color.White)
                        renderFailed || player == null -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = "播放器不可用",
                                color = Color.White.copy(alpha = 0.85f),
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                text = "可尝试切换其他频道或线路",
                                color = Color.White.copy(alpha = 0.45f),
                                fontSize = 12.sp,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                        }
                        else -> Text(
                            text = "直播流加载中…",
                            color = Color.White.copy(alpha = 0.5f),
                            fontSize = 12.sp,
                        )
                    }
                }
            }
            // 顶部信息条：直播/回看徽标 + 标题 + 分辨率（叠在画面上，随控制层一起淡出）
            if (hasChannel) {
                Box(
                    Modifier
                        .align(Alignment.TopStart)
                        .fillMaxWidth()
                        .height(playerDim(140f))
                        .background(DefaultTopGradient)
                        .alpha(if (controlsVisible) 1f else 0f),
                )
                Row(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .fillMaxWidth()
                        .padding(start = edge, end = edge, top = playerDim(12f))
                        .alpha(if (controlsVisible) 1f else 0f),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LiveInfoPill {
                        Box(
                            Modifier
                                .size(playerDim(8f))
                                .clip(CircleShape)
                                .background(
                                    if (playing.replay) {
                                        Color.White.copy(alpha = 0.6f)
                                    } else {
                                        Color(0xFFFF5252)
                                    },
                                ),
                        )
                        Spacer(Modifier.width(playerDim(8f)))
                        Text(
                            text = stringResource(
                                if (playing.replay) Res.string.live_replaying else Res.string.live_on_air,
                            ),
                            color = Color.White.copy(alpha = 0.9f),
                            fontSize = playerTextSize(20f),
                        )
                    }
                    Spacer(Modifier.width(playerDim(10f)))
                    Text(
                        text = title,
                        color = Color.White,
                        fontSize = playerTextSize(26f),
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = playerDim(420f)),
                    )
                    val s = snapshot
                    if (s != null && s.width > 0) {
                        Spacer(Modifier.width(playerDim(10f)))
                        LiveInfoPill {
                            Text(
                                text = s.width.toString() + "×" + s.height.toString(),
                                color = Color.White.copy(alpha = 0.78f),
                                fontSize = playerTextSize(18f),
                            )
                        }
                    }
                    if (s?.pausedForCache == true) {
                        Spacer(Modifier.width(playerDim(10f)))
                        CircularProgressIndicator(
                            modifier = Modifier.size(playerDim(22f)),
                            strokeWidth = 2.dp,
                            color = Color.White,
                        )
                    }
                }
            }
            // 底部控制层：与点播播放器同款渐变 + 图标按压效果，叠在画面上随控制层淡出
            if (hasChannel) {
                Column(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(DefaultBottomGradient)
                        .padding(start = edge, end = edge, top = 10.dp, bottom = 6.dp)
                        .alpha(if (controlsVisible) 1f else 0f),
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(top = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val paused = snapshot?.paused == true
                        TransportButton(
                            iconRes = if (paused) Res.drawable.player_ic_play else Res.drawable.player_ic_pause,
                            description = if (paused) "播放" else "暂停",
                            box = playerDim(70f),
                            scale = if (paused) 0.82f else 0.71f,
                            onClick = {
                                player?.setPaused(!paused)
                                wake()
                            },
                        )
                        // 线路切换：与手机端一致，点一下循环到下一条线路（多线路才显示）
                        if (lineCount > 1) {
                            Spacer(Modifier.width(playerDim(10f)))
                            Box(
                                Modifier.playerPressEffect(onTap = {
                                    onNextSource()
                                    wake()
                                }),
                            ) {
                                LiveInfoPill {
                                    Text(
                                        text = stringResource(
                                            Res.string.live_line_index,
                                            (playing.sourceIndex + 1).coerceAtMost(lineCount),
                                            lineCount,
                                        ),
                                        color = Color.White,
                                        fontSize = playerTextSize(20f),
                                        fontWeight = FontWeight.Medium,
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        Box(
                            Modifier
                                .size(playerDim(60f))
                                .playerPressEffect(onTap = {
                                    val next = !muted
                                    muted = next
                                    player?.setMuted(next)
                                    wake()
                                }),
                            contentAlignment = Alignment.Center,
                        ) {
                            Image(
                                painter = painterResource(Res.drawable.player_ic_volume),
                                contentDescription = "静音",
                                modifier = Modifier
                                    .size(playerDim(38f) * 0.8f)
                                    .alpha(if (muted) 0.45f else 1f),
                            )
                        }
                        Spacer(Modifier.width(playerDim(10f)))
                        LiveVolumeBar(
                            value = volume,
                            onChange = { next ->
                                volume = next
                                player?.setVolume(next)
                                if (muted && next > 0) {
                                    muted = false
                                    player?.setMuted(false)
                                }
                                wake()
                            },
                            modifier = Modifier.width(playerDim(150f)),
                        )
                        Spacer(Modifier.width(playerDim(16f)))
                        TransportButton(
                            iconRes = Res.drawable.player_ic_fullscreen,
                            description = if (fullscreen) "退出全屏" else "全屏",
                            box = playerDim(70f),
                            scale = 0.62f,
                            onClick = {
                                onToggleFullscreen()
                                wake()
                            },
                        )
                    }
                }
            }
        }
}

/** 与点播播放器同款的半透明胶囊底：徽标/线路这类短文本都压在画面上。 */
@Composable
private fun LiveInfoPill(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Row(
        modifier
            .background(Color.Black.copy(alpha = OVERLAY_PILL_ALPHA), RoundedCornerShape(50))
            .padding(horizontal = playerDim(10f), vertical = playerDim(5f)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        content()
    }
}

/** 音量细条：点/拖直接改音量，画法与点播的进度条一致（白线 + 圆点）。 */
@Composable
private fun LiveVolumeBar(
    value: Int,
    onChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    var widthPx by remember { mutableIntStateOf(1) }
    fun emit(x: Float) {
        val frac = (x / widthPx.toFloat()).coerceIn(0f, 1f)
        onChange((frac * MAX_VOLUME).roundToInt())
    }
    Box(
        modifier = modifier
            .height(playerDim(28f))
            .onSizeChanged { widthPx = it.width.coerceAtLeast(1) }
            .pointerInput(Unit) { detectTapGestures(onTap = { emit(it.x) }) }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(onDragStart = { emit(it.x) }) { change, _ ->
                    emit(change.position.x)
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxWidth().height(playerDim(8f))) {
            val cy = size.height / 2f
            val stroke = size.height / 2f
            drawLine(
                color = Color.White.copy(alpha = 0.3f),
                start = Offset(0f, cy),
                end = Offset(size.width, cy),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
            val x = size.width * (value.coerceIn(0, MAX_VOLUME) / MAX_VOLUME.toFloat())
            drawLine(
                color = Color.White,
                start = Offset(0f, cy),
                end = Offset(x, cy),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
            drawCircle(color = Color.White, radius = stroke * 1.4f, center = Offset(x, cy))
        }
    }
}

private const val MAX_VOLUME = 100

private const val CONTROLS_AUTO_HIDE_MS = 3500L

/** 换台后这段时间内的帧视为上一路的残留（mpv stop 之前已经解码在途的帧）。 */
private const val STALE_FRAME_GUARD_MS = 250L

private const val TAG = "echo-desktop live-player"
