package com.github.avbox.desktop.page

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBackIosNew
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.LocalAwtWindow
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.github.avbox.desktop.data.DesktopSourceClient
import com.github.avbox.desktop.player.DesktopMpvPlayer
import com.github.avbox.desktop.player.MpvFrameSink
import com.github.avbox.desktop.player.MpvKernelListener
import com.github.avbox.desktop.player.MpvLibrary
import com.github.avbox.desktop.player.MpvRenderHost
import com.github.avbox.desktop.player.MpvSnapshot
import com.github.avbox.desktop.player.MpvTrack
import com.github.avbox.osc.bean.SourceBean
import com.github.avbox.ui.resources.Res
import com.github.avbox.ui.resources.player_ic_forward_10
import com.github.avbox.ui.resources.player_ic_fullscreen
import com.github.avbox.ui.resources.player_ic_menu_episodes
import com.github.avbox.ui.resources.player_ic_menu_subtitle
import com.github.avbox.ui.resources.player_ic_next
import com.github.avbox.ui.resources.player_ic_params
import com.github.avbox.ui.resources.player_ic_params_speed
import com.github.avbox.ui.resources.player_ic_pause
import com.github.avbox.ui.resources.player_ic_play
import com.github.avbox.ui.resources.player_ic_prev
import com.github.avbox.ui.resources.player_ic_replay_10
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import java.awt.Desktop
import java.net.URI
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/** 播放页右侧抽屉。 */
private enum class PlayerPanel { Episodes, Settings }

/**
 * 桌面端播放页：mpv software render → [MpvFrameSink] 位图，绘制阶段 `drawImage` 直显。
 *
 * 控件对齐手机端播放器：顶栏（返回 / 标题 / 集次）、底部进度条 + 传输键
 * （上一集 / 后退 10s / 播放暂停 / 前进 10s / 下一集）、右侧选集抽屉（网格 + 当前集定位）、
 * 设置抽屉（倍速 / 画面比例 / 音量 / 字幕 / 音轨 / 硬解 / 截图）、全屏、播完自动连播下一集。
 */
@OptIn(ExperimentalComposeUiApi::class)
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
                        endFileHolder.onError?.invoke(error)
                    } else if (reason == MpvLibrary.END_FILE_REASON_EOF) {
                        endFileHolder.onEof?.invoke()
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
    val episodeCount = episodes.size

    // 渲染状态
    var frameTick by remember { mutableIntStateOf(0) }
    var displaySize by remember { mutableStateOf(IntSize.Zero) }
    var snapshot by remember { mutableStateOf<MpvSnapshot?>(null) }
    var renderHost by remember { mutableStateOf<MpvRenderHost?>(null) }
    var renderFailed by remember { mutableStateOf(false) }

    // UI 状态
    var controlsVisible by remember { mutableStateOf(true) }
    var autoHideKey by remember { mutableIntStateOf(0) }
    var seeking by remember { mutableFloatStateOf(Float.NaN) }
    var volumeVisible by remember { mutableStateOf(false) }
    var panel by remember { mutableStateOf<PlayerPanel?>(null) }
    var resolving by remember { mutableStateOf(false) }
    var resolveError by remember { mutableStateOf<String?>(null) }
    var playbackError by remember { mutableStateOf<String?>(null) }
    var aspect by remember { mutableStateOf(ASPECT_AUTO) }
    var tracks by remember { mutableStateOf<List<MpvTrack>>(emptyList()) }
    var hwdec by remember { mutableStateOf(true) }
    var fullscreen by remember {
        mutableStateOf(com.github.avbox.desktop.DesktopWindowHost.isFullscreen())
    }

    val scope = rememberCoroutineScope()
    val awtWindow = LocalAwtWindow.current
    // 键盘快捷键要落在播放页根节点上：focusable() 只是「可获焦」，不主动 request 就永远拿不到按键
    val focusRequester = remember { FocusRequester() }

    fun wakeControls() {
        controlsVisible = true
        autoHideKey++
    }

    fun maximizeFallback(window: java.awt.Window) {
        val frame = window as? java.awt.Frame ?: return
        val maximized =
            (frame.extendedState and java.awt.Frame.MAXIMIZED_BOTH) == java.awt.Frame.MAXIMIZED_BOTH
        frame.extendedState = if (maximized) java.awt.Frame.NORMAL else java.awt.Frame.MAXIMIZED_BOTH
        fullscreen = !maximized
    }

    fun toggleFullscreen() {
        // 优先走 Main 注册的 WindowPlacement 全屏（能隐藏标题栏 + 覆盖任务栏）
        val viaHost = com.github.avbox.desktop.DesktopWindowHost.toggleFullscreen
        if (viaHost != null) {
            fullscreen = viaHost()
            wakeControls()
            return
        }
        val window = awtWindow as? java.awt.Window ?: return
        val device = window.graphicsConfiguration?.device
        if (device == null) return
        try {
            if (device.fullScreenWindow != null) {
                device.fullScreenWindow = null
                fullscreen = false
            } else if (device.isFullScreenSupported) {
                device.fullScreenWindow = window
                fullscreen = true
            } else {
                maximizeFallback(window)
            }
        } catch (t: Throwable) {
            // 独占全屏在某些显卡/远程桌面下会失败，退回最大化
            maximizeFallback(window)
        }
        wakeControls()
    }

    fun playEpisode(index: Int) {
        if (index !in episodes.indices) return
        currentIndex = index
        seeking = Float.NaN
        resolveError = null
        playbackError = null
        wakeControls()
    }

    fun refreshTracks() {
        val p = player ?: return
        scope.launch { tracks = runCatching { p.readTracks() }.getOrDefault(emptyList()) }
    }

    LaunchedEffect(Unit) {
        endFileHolder.onError = { playbackError = "播放失败（mpv error " + it + "），可换线路/换集重试" }
        // 播完自动下一集（与 APP 一致）；最后一集停在结尾
        endFileHolder.onEof = {
            if (currentIndex < episodeCount - 1) playEpisode(currentIndex + 1)
        }
    }

    val videoWidth = snapshot?.width ?: 0
    val videoHeight = snapshot?.height ?: 0

    DisposableEffect(Unit) {
        onDispose {
            // 全屏是窗口级状态：离开播放页必须还原，否则列表页也停在全屏
            runCatching { com.github.avbox.desktop.DesktopWindowHost.exitFullscreen?.invoke() }
            runCatching {
                val window = awtWindow as? java.awt.Window
                val device = window?.graphicsConfiguration?.device
                if (device != null && device.fullScreenWindow === window) {
                    device.fullScreenWindow = null
                }
            }
            renderHost?.close()
            player?.close()
        }
    }

    LaunchedEffect(player) {
        if (player != null) {
            renderHost = player.createRenderHost(sink)
            renderFailed = renderHost == null
        }
    }

    LaunchedEffect(Unit) {
        sink.onFrameReady = { frameTick++ }
        tickHolder.onTick = { snapshot = it }
        // 等首帧组合完成再请求焦点（太早 request 会抛 NotInitialized）
        withFrameNanos { }
        runCatching { focusRequester.requestFocus() }
    }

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
            is DesktopSourceClient.Outcome.Ok -> {
                p.load(outcome.value.url, outcome.value.headers, hls = outcome.value.isHls)
            }

            is DesktopSourceClient.Outcome.Err -> {
                resolveError = outcome.message
            }
        }
        resolving = false
    }

    // 控制条自动隐藏：暂停中 / 面板打开时不隐藏
    LaunchedEffect(controlsVisible, autoHideKey, panel, snapshot?.paused) {
        if (controlsVisible && panel == null && snapshot?.paused != true) {
            kotlinx.coroutines.delay(CONTROLS_AUTO_HIDE_MS)
            controlsVisible = false
        }
    }

    fun keyboardAction(key: Key): Boolean = when (key) {
        Key.Spacebar -> {
            player?.setPaused(!(snapshot?.paused ?: false))
            wakeControls()
            true
        }

        Key.DirectionLeft -> {
            player?.seekTo((snapshot?.positionMs ?: 0L) - SEEK_STEP_MS)
            wakeControls()
            true
        }

        Key.DirectionRight -> {
            player?.seekTo((snapshot?.positionMs ?: 0L) + SEEK_STEP_MS)
            wakeControls()
            true
        }

        Key.DirectionUp -> {
            player?.setVolume(((snapshot?.volume ?: 100) + 5).coerceAtMost(150))
            wakeControls()
            true
        }

        Key.DirectionDown -> {
            player?.setVolume(((snapshot?.volume ?: 100) - 5).coerceAtLeast(0))
            wakeControls()
            true
        }

        Key.Escape -> {
            // 先关面板，再退出播放
            if (panel != null) {
                panel = null
                wakeControls()
            } else {
                onClose()
            }
            true
        }

        Key.F -> {
            toggleFullscreen()
            true
        }

        Key.N -> {
            if (currentIndex < episodeCount - 1) playEpisode(currentIndex + 1)
            true
        }

        Key.B -> {
            if (currentIndex > 0) playEpisode(currentIndex - 1)
            true
        }

        else -> false
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            // 视频帧：绘制阶段读 frameTick 驱动重绘 + drawImage
            // （组合阶段 pull 返回同一 ImageBitmap 实例，Compose 判定参数未变不会重绘 → 只出第一帧）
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
            .pointerMove { wakeControls() }
            .focusRequester(focusRequester)
            .onKeyEvent { event ->
                if (event.type == KeyEventType.KeyUp) keyboardAction(event.key) else false
            }
            .focusable()
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = {
                        controlsVisible = !controlsVisible
                        autoHideKey++
                        runCatching { focusRequester.requestFocus() }
                    },
                    onDoubleTap = { toggleFullscreen() },
                )
            },
    ) {
        if (frameTick == 0) {
            Text(
                "AVBox",
                color = Color(0x22FFFFFF),
                style = MaterialTheme.typography.displayLarge,
                modifier = Modifier.align(Alignment.Center),
            )
        }

        if (snapshot?.pausedForCache == true || resolving) {
            CircularProgressIndicator(
                strokeWidth = 3.dp,
                color = Color.White,
                modifier = Modifier.align(Alignment.Center).size(44.dp),
            )
        }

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

        // 暂停时中央大播放键（APP 习惯）
        if (snapshot?.paused == true && panel == null) {
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .size(78.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color.White.copy(alpha = 0.92f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) {
                        player.setPaused(false)
                        wakeControls()
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(Res.drawable.player_ic_play),
                    contentDescription = "播放",
                    tint = Color.Black,
                    modifier = Modifier.size(38.dp),
                )
            }
        }

        AnimatedVisibility(
            visible = controlsVisible || panel != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            PlayerTopBarArea(
                title = title,
                currentIndex = currentIndex,
                episodeCount = episodeCount,
                videoWidth = videoWidth,
                videoHeight = videoHeight,
                onBack = onClose,
                onEpisodes = { panel = if (panel == PlayerPanel.Episodes) null else PlayerPanel.Episodes },
                onSettings = {
                    panel = if (panel == PlayerPanel.Settings) null else PlayerPanel.Settings
                    refreshTracks()
                },
                onFullscreen = { toggleFullscreen() },
                fullscreen = fullscreen,
                episodesActive = panel == PlayerPanel.Episodes,
                settingsActive = panel == PlayerPanel.Settings,
            )
        }

        AnimatedVisibility(
            visible = controlsVisible || panel != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            PlayerBottomArea(
                snapshot = snapshot,
                seeking = seeking,
                volumeVisible = volumeVisible,
                currentIndex = currentIndex,
                episodeCount = episodeCount,
                onSeek = { seeking = it },
                onSeekFinished = {
                    if (!seeking.isNaN()) player.seekTo(seeking.toLong())
                    seeking = Float.NaN
                },
                onPlayPause = {
                    player.setPaused(!(snapshot?.paused ?: false))
                    wakeControls()
                },
                onSeekBack = {
                    player.seekTo((snapshot?.positionMs ?: 0L) - SEEK_STEP_MS)
                    wakeControls()
                },
                onSeekForward = {
                    player.seekTo((snapshot?.positionMs ?: 0L) + SEEK_STEP_MS)
                    wakeControls()
                },
                onPrev = { if (currentIndex > 0) playEpisode(currentIndex - 1) },
                onNext = { if (currentIndex < episodeCount - 1) playEpisode(currentIndex + 1) },
                onVolumeToggle = { volumeVisible = !volumeVisible },
                onVolume = { player.setVolume(it); player.setMuted(false) },
                onMuteToggle = { player.setMuted(snapshot?.muted != true); wakeControls() },
                onSpeed = { player.setSpeed(it); wakeControls() },
                onSubtitleToggle = {
                    player.setSubtitleVisible(snapshot?.subtitleVisible != true)
                    wakeControls()
                },
                onEpisodes = { panel = if (panel == PlayerPanel.Episodes) null else PlayerPanel.Episodes },
                onSettings = {
                    panel = if (panel == PlayerPanel.Settings) null else PlayerPanel.Settings
                    refreshTracks()
                },
                fullscreen = fullscreen,
                onFullscreen = { toggleFullscreen() },
            )
        }

        AnimatedVisibility(
            visible = panel != null,
            enter = slideInHorizontally { it },
            exit = slideOutHorizontally { it },
            modifier = Modifier.align(Alignment.CenterEnd),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .width(if (panel == PlayerPanel.Episodes) 440.dp else 408.dp)
                    .background(Color(0xF21A1A1E)),
            ) {
                when (panel) {
                    PlayerPanel.Episodes -> EpisodesPanel(
                        episodes = episodes,
                        currentIndex = currentIndex,
                        onSelect = {
                            playEpisode(it)
                            panel = null
                        },
                        onClose = { panel = null },
                    )

                    PlayerPanel.Settings -> SettingsPanel(
                        snapshot = snapshot,
                        tracks = tracks,
                        aspect = aspect,
                        hwdec = hwdec,
                        onAspect = {
                            aspect = it
                            player.setAspectOverride(aspectValueOf(it))
                            player.setPanscan(if (it == ASPECT_FILL) 1f else 0f)
                        },
                        onHwdec = {
                            hwdec = it
                            player.setHwdec(it)
                        },
                        onSpeed = { player.setSpeed(it) },
                        onVolume = { player.setVolume(it); player.setMuted(false) },
                        onMute = { player.setMuted(it) },
                        onSubtitle = { player.setSubtitleVisible(it) },
                        onAudioTrack = { player.setAudioTrack(it); refreshTracks() },
                        onSubtitleTrack = { player.setSubtitleTrack(it); refreshTracks() },
                        onScreenshot = { player.screenshot(screenshotPath()) },
                        onClose = { panel = null },
                    )

                    null -> Unit
                }
            }
        }
    }
}

/* ------------------------------------------------------------------ 顶栏 */

@Composable
private fun PlayerTopBarArea(
    title: String,
    currentIndex: Int,
    episodeCount: Int,
    videoWidth: Int,
    videoHeight: Int,
    onBack: () -> Unit,
    onEpisodes: () -> Unit,
    onSettings: () -> Unit,
    onFullscreen: () -> Unit,
    fullscreen: Boolean,
    episodesActive: Boolean,
    settingsActive: Boolean,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    0f to Color.Black.copy(alpha = 0.78f),
                    0.45f to Color.Black.copy(alpha = 0.34f),
                    1f to Color.Transparent,
                )
            )
            .padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlayerRoundButton(
            icon = Icons.Filled.ArrowBackIosNew,
            description = "返回",
            box = 40.dp,
            iconSize = 19.dp,
            onClick = onBack,
        )
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                title.ifBlank { "播放中" },
                color = Color.White,
                fontSize = 19.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val meta = buildList {
                if (videoWidth > 0 && videoHeight > 0) {
                    add(videoWidth.toString() + "×" + videoHeight)
                }
                if (episodeCount > 1) {
                    add("第 " + (currentIndex + 1) + " 集 / 共 " + episodeCount + " 集")
                }
            }.joinToString(" · ")
            if (meta.isNotEmpty()) {
                Text(
                    meta,
                    color = Color.White.copy(alpha = 0.7f),
                    fontSize = 12.sp,
                    modifier = Modifier.padding(top = 3.dp),
                )
            }
        }
        PlayerActionIcon(
            iconRes = Res.drawable.player_ic_menu_episodes,
            description = "选集",
            active = episodesActive,
            onClick = onEpisodes,
        )
        PlayerActionIcon(
            iconRes = Res.drawable.player_ic_params,
            description = "设置",
            active = settingsActive,
            onClick = onSettings,
        )
        PlayerActionIcon(
            iconRes = Res.drawable.player_ic_fullscreen,
            description = if (fullscreen) "退出全屏" else "全屏",
            active = false,
            onClick = onFullscreen,
        )
    }
}

/* ------------------------------------------------------------------ 底栏 */

@Composable
private fun PlayerBottomArea(
    snapshot: MpvSnapshot?,
    seeking: Float,
    volumeVisible: Boolean,
    currentIndex: Int,
    episodeCount: Int,
    onSeek: (Float) -> Unit,
    onSeekFinished: () -> Unit,
    onPlayPause: () -> Unit,
    onSeekBack: () -> Unit,
    onSeekForward: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onVolumeToggle: () -> Unit,
    onVolume: (Int) -> Unit,
    onMuteToggle: () -> Unit,
    onSpeed: (Float) -> Unit,
    onSubtitleToggle: () -> Unit,
    onEpisodes: () -> Unit,
    onSettings: () -> Unit,
    fullscreen: Boolean,
    onFullscreen: () -> Unit,
) {
    val paused = snapshot?.paused ?: true
    val position = snapshot?.positionMs ?: 0L
    val duration = snapshot?.durationMs ?: 0L
    val speed = snapshot?.speed ?: 1f
    val volume = snapshot?.volume ?: 100
    val muted = snapshot?.muted ?: false
    val subtitleVisible = snapshot?.subtitleVisible ?: true
    val shown = if (seeking.isNaN()) position else seeking.toLong()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    0f to Color.Transparent,
                    0.35f to Color.Black.copy(alpha = 0.42f),
                    1f to Color.Black.copy(alpha = 0.9f),
                )
            )
            .padding(start = 26.dp, end = 26.dp, top = 44.dp, bottom = 16.dp),
    ) {
        // 时间胶囊（APP：左上角黑色圆角 pill「当前 / 总长」）
        Row(verticalAlignment = Alignment.CenterVertically) {
            TimePill(position = shown, duration = duration)
            Spacer(Modifier.weight(1f))
            PlayerTextChip(
                label = if (speed == 1f) "倍速" else formatSpeed(speed),
                iconRes = Res.drawable.player_ic_params_speed,
                onClick = { onSpeed(nextSpeed(speed)) },
            )
            Spacer(Modifier.width(8.dp))
            PlayerTextChip(
                label = if (subtitleVisible) "字幕开" else "字幕关",
                iconRes = Res.drawable.player_ic_menu_subtitle,
                active = !subtitleVisible,
                onClick = onSubtitleToggle,
            )
        }

        Spacer(Modifier.height(2.dp))

        PlayerSeekBar(
            position = position,
            duration = duration,
            seeking = seeking,
            onSeek = onSeek,
            onSeekFinished = onSeekFinished,
        )

        Spacer(Modifier.height(6.dp))

        // 左音量 / 中传输键 / 右 chip：用三层对齐，避免中间组被左右不对称的宽度挤偏
        Box(modifier = Modifier.fillMaxWidth().height(58.dp)) {
            // 左：音量（图标 = 静音开关，数值 = 展开滑块）
            Row(
                modifier = Modifier.align(Alignment.CenterStart),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PlayerRoundButton(
                    icon = Icons.Filled.VolumeUp,
                    description = if (muted) "取消静音" else "静音",
                    box = 38.dp,
                    iconSize = 20.dp,
                    tint = Color.White.copy(alpha = if (muted) 0.45f else 1f),
                    onClick = onMuteToggle,
                )
                Box(
                    modifier = Modifier
                        .height(26.dp)
                        .clip(RoundedCornerShape(50))
                        .background(Color.Black.copy(alpha = 0.42f))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onVolumeToggle,
                        )
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        (if (muted) 0 else volume).toString(),
                        color = Color.White.copy(alpha = 0.85f),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
                AnimatedVisibility(visible = volumeVisible, enter = fadeIn(), exit = fadeOut()) {
                    Slider(
                        value = volume.toFloat(),
                        valueRange = 0f..150f,
                        onValueChange = { onVolume(it.roundToInt()) },
                        colors = SliderDefaults.colors(
                            thumbColor = Color.White,
                            activeTrackColor = Color.White,
                            inactiveTrackColor = Color.White.copy(alpha = 0.26f),
                        ),
                        modifier = Modifier
                            .width(130.dp)
                            .height(22.dp)
                            .padding(start = 6.dp),
                    )
                }
            }

            // 中：传输键（顺序对齐 APP：后退 10s / 播放暂停 / 前进 10s / 上一集 / 下一集）
            Row(
                modifier = Modifier.align(Alignment.Center),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PlayerTransportButton(
                    iconRes = Res.drawable.player_ic_replay_10,
                    description = "后退 10 秒",
                    onClick = onSeekBack,
                )
                PlayerTransportButton(
                    iconRes = if (paused) Res.drawable.player_ic_play else Res.drawable.player_ic_pause,
                    description = if (paused) "播放" else "暂停",
                    primary = true,
                    onClick = onPlayPause,
                )
                PlayerTransportButton(
                    iconRes = Res.drawable.player_ic_forward_10,
                    description = "前进 10 秒",
                    onClick = onSeekForward,
                )
                PlayerTransportButton(
                    iconRes = Res.drawable.player_ic_prev,
                    description = "上一集",
                    enabled = currentIndex > 0,
                    onClick = onPrev,
                )
                PlayerTransportButton(
                    iconRes = Res.drawable.player_ic_next,
                    description = "下一集",
                    enabled = currentIndex < episodeCount - 1,
                    onClick = onNext,
                )
            }

            // 右：选集 / 设置 / 全屏
            Row(
                modifier = Modifier.align(Alignment.CenterEnd),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PlayerTextChip(
                    label = "选集",
                    iconRes = Res.drawable.player_ic_menu_episodes,
                    onClick = onEpisodes,
                )
                PlayerTextChip(
                    label = "设置",
                    iconRes = Res.drawable.player_ic_params,
                    onClick = onSettings,
                )
                PlayerTextChip(
                    label = if (fullscreen) "还原" else "全屏",
                    iconRes = Res.drawable.player_ic_fullscreen,
                    onClick = onFullscreen,
                )
            }
        }
    }
}

/** 时间胶囊：黑底圆角，白字「当前 / 总长」（对齐 APP 底部时间 pill）。 */
@Composable
private fun TimePill(position: Long, duration: Long) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(Color.Black.copy(alpha = 0.5f))
            .padding(horizontal = 12.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            formatTime(position),
            color = Color.White,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
        )
        Text(
            " / " + formatTime(duration),
            color = Color.White.copy(alpha = 0.6f),
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

/**
 * 自绘进度条：轨道 5dp → hover/拖动 7dp，白色已播段 + 白色圆形滑块。
 * 拖动时只更新预览值，松手才 seek（避免每像素发一次 seek 命令）。
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun PlayerSeekBar(
    position: Long,
    duration: Long,
    seeking: Float,
    onSeek: (Float) -> Unit,
    onSeekFinished: () -> Unit,
) {
    val maxLen = if (duration > 0) duration.toFloat() else 1f
    val enabled = duration > 0
    var widthPx by remember { mutableFloatStateOf(1f) }
    var hovered by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }
    var dragX by remember { mutableFloatStateOf(0f) }

    val baseFraction = if (!seeking.isNaN()) {
        (seeking / maxLen).coerceIn(0f, 1f)
    } else {
        (position.toFloat() / maxLen).coerceIn(0f, 1f)
    }
    val fraction = if (dragging) (dragX / widthPx).coerceIn(0f, 1f) else baseFraction

    val active = hovered || dragging
    val trackDp by animateFloatAsState(
        targetValue = if (active) 9f else 6f,
        animationSpec = tween(120),
        label = "seekTrack",
    )
    val thumbDp by animateFloatAsState(
        targetValue = if (active) 16f else 10f,
        animationSpec = tween(120),
        label = "seekThumb",
    )

    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(26.dp)
            .onSizeChanged { widthPx = it.width.toFloat().coerceAtLeast(1f) }
            .onPointerEvent(PointerEventType.Enter) { hovered = true }
            .onPointerEvent(PointerEventType.Exit) { hovered = false }
            .pointerInput(enabled, maxLen) {
                if (!enabled) return@pointerInput
                detectTapGestures { offset ->
                    val f = (offset.x / widthPx).coerceIn(0f, 1f)
                    onSeek(f * maxLen)
                    onSeekFinished()
                }
            }
            .pointerInput(enabled, maxLen) {
                if (!enabled) return@pointerInput
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        dragging = true
                        dragX = offset.x.coerceIn(0f, widthPx)
                        onSeek((dragX / widthPx).coerceIn(0f, 1f) * maxLen)
                    },
                    onDragEnd = {
                        if (dragging) {
                            onSeek((dragX / widthPx).coerceIn(0f, 1f) * maxLen)
                            onSeekFinished()
                        }
                        dragging = false
                    },
                    onDragCancel = { dragging = false },
                ) { change, amount ->
                    if (dragging) {
                        dragX = (dragX + amount).coerceIn(0f, widthPx)
                        onSeek((dragX / widthPx).coerceIn(0f, 1f) * maxLen)
                        change.consume()
                    }
                }
            },
    ) {
        val centerY = size.height / 2f
        val trackH = trackDp.dp.toPx()
        val thumbR = thumbDp.dp.toPx() / 2f
        val corner = CornerRadius(trackH / 2f)
        drawRoundRect(
            color = Color.White.copy(alpha = if (active) 0.38f else 0.28f),
            topLeft = Offset(0f, centerY - trackH / 2f),
            size = androidx.compose.ui.geometry.Size(size.width, trackH),
            cornerRadius = corner,
        )
        val playedW = size.width * fraction
        if (playedW > 0f) {
            drawRoundRect(
                color = Color.White.copy(alpha = 0.95f),
                topLeft = Offset(0f, centerY - trackH / 2f),
                size = androidx.compose.ui.geometry.Size(playedW, trackH),
                cornerRadius = corner,
            )
        }
        val cx = (size.width * fraction).coerceIn(thumbR, size.width - thumbR)
        if (thumbR > 0f) {
            // 暗描边让白点在亮画面上不糊
            drawCircle(
                Color.Black.copy(alpha = 0.35f),
                radius = thumbR + 1.5.dp.toPx(),
                center = Offset(cx, centerY),
            )
            drawCircle(Color.White, radius = thumbR, center = Offset(cx, centerY))
        }
    }
}

/* ------------------------------------------------------------------ 控件 */

@Composable
private fun PlayerTransportButton(
    iconRes: DrawableResource,
    description: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    primary: Boolean = false,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val box = if (primary) 58.dp else 46.dp
    val icon = if (primary) 30.dp else 24.dp
    val background = when {
        primary && !hovered -> Color.White.copy(alpha = 0.94f)
        primary -> Color.White
        hovered && enabled -> Color.White.copy(alpha = 0.16f)
        else -> Color.Transparent
    }
    Box(
        modifier = Modifier
            .size(box)
            .clip(RoundedCornerShape(50))
            .background(background)
            .clickable(
                enabled = enabled,
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = description,
            tint = if (primary) {
                Color.Black
            } else {
                Color.White.copy(alpha = if (enabled) 0.95f else 0.3f)
            },
            modifier = Modifier.size(icon),
        )
    }
}

/** 顶栏右上角圆形图标键（选集 / 设置 / 全屏），active 时反色。 */
@Composable
private fun PlayerActionIcon(
    iconRes: DrawableResource,
    description: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val background = when {
        active -> Color.White
        hovered -> Color.White.copy(alpha = 0.2f)
        else -> Color.White.copy(alpha = 0.1f)
    }
    Box(
        modifier = Modifier
            .padding(start = 8.dp)
            .size(40.dp)
            .clip(RoundedCornerShape(50))
            .background(background)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = description,
            tint = if (active) Color.Black else Color.White,
            modifier = Modifier.size(20.dp),
        )
    }
}

/** 圆形图标键（返回 / 音量），带 hover 底色。 */
@Composable
private fun PlayerRoundButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    box: Dp,
    iconSize: Dp,
    onClick: () -> Unit,
    tint: Color = Color.White,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Box(
        modifier = Modifier
            .size(box)
            .clip(RoundedCornerShape(50))
            .background(Color.White.copy(alpha = if (hovered) 0.18f else 0.1f))
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            contentDescription = description,
            tint = tint,
            modifier = Modifier.size(iconSize),
        )
    }
}

@Composable
private fun PlayerTextChip(
    label: String,
    onClick: () -> Unit,
    active: Boolean = false,
    iconRes: DrawableResource? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val background = when {
        active -> Color.White.copy(alpha = 0.9f)
        hovered -> Color.White.copy(alpha = 0.24f)
        else -> Color.White.copy(alpha = 0.13f)
    }
    val contentColor = if (active) Color.Black else Color.White
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(background)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (iconRes != null) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = label,
                tint = contentColor,
                modifier = Modifier.size(15.dp),
            )
            Spacer(Modifier.width(6.dp))
        }
        Text(
            label,
            color = contentColor,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
    }
}

/* ------------------------------------------------------------------ 选集 */

@Composable
private fun EpisodesPanel(
    episodes: List<Pair<String, String>>,
    currentIndex: Int,
    onSelect: (Int) -> Unit,
    onClose: () -> Unit,
) {
    val gridState = rememberLazyGridState()
    LaunchedEffect(currentIndex) {
        if (episodes.isNotEmpty()) {
            runCatching { gridState.scrollToItem(currentIndex.coerceIn(0, episodes.lastIndex)) }
        }
    }
    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "选集",
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            Text(
                "共 " + episodes.size + " 集",
                color = Color.White.copy(alpha = 0.6f),
                fontSize = 12.sp,
            )
            Spacer(Modifier.width(10.dp))
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(50))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onClose,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text("✕", color = Color.White.copy(alpha = 0.8f), fontSize = 14.sp)
            }
        }
        Spacer(Modifier.height(12.dp))
        LazyVerticalGrid(
            columns = GridCells.Adaptive(64.dp),
            state = gridState,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            itemsIndexed(episodes) { index, item ->
                EpisodeCell(
                    text = item.first.ifEmpty { (index + 1).toString() },
                    selected = index == currentIndex,
                    onClick = { onSelect(index) },
                )
            }
        }
    }
}

@Composable
private fun EpisodeCell(text: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .heightIn(min = 42.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(
                if (selected) MaterialTheme.colorScheme.primary
                else Color.White.copy(alpha = 0.09f)
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 8.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            color = if (selected) MaterialTheme.colorScheme.onPrimary else Color.White,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/* ------------------------------------------------------------------ 设置 */

@Composable
private fun SettingsPanel(
    snapshot: MpvSnapshot?,
    tracks: List<MpvTrack>,
    aspect: String,
    hwdec: Boolean,
    onAspect: (String) -> Unit,
    onHwdec: (Boolean) -> Unit,
    onSpeed: (Float) -> Unit,
    onVolume: (Int) -> Unit,
    onMute: (Boolean) -> Unit,
    onSubtitle: (Boolean) -> Unit,
    onAudioTrack: (Int) -> Unit,
    onSubtitleTrack: (Int) -> Unit,
    onScreenshot: () -> Unit,
    onClose: () -> Unit,
) {
    val speed = snapshot?.speed ?: 1f
    val volume = snapshot?.volume ?: 100
    val muted = snapshot?.muted ?: false
    val subtitleVisible = snapshot?.subtitleVisible ?: true
    val audioTracks = tracks.filter { it.type == "audio" }
    val subTracks = tracks.filter { it.type == "sub" }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 18.dp, vertical = 16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "播放设置",
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(50))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onClose,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text("✕", color = Color.White.copy(alpha = 0.8f), fontSize = 14.sp)
            }
        }

        Spacer(Modifier.height(10.dp))

        rememberScrollState().let { scroll ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(scroll),
            ) {
                PanelSection("播放速度") {
                    // 8 档塞一行会溢出（3x 被面板右边缘切掉），拆成两行各 4 档
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        SPEED_OPTIONS.chunked(4).forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                row.forEach { option ->
                                    PlayerTextChip(
                                        label = formatSpeed(option),
                                        active = kotlin.math.abs(speed - option) < 0.01f,
                                        onClick = { onSpeed(option) },
                                    )
                                }
                            }
                        }
                    }
                }

                PanelSection("画面比例") {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ASPECT_OPTIONS.forEach { option ->
                            PlayerTextChip(
                                label = option,
                                active = option == aspect,
                                onClick = { onAspect(option) },
                            )
                        }
                    }
                }

                PanelSection("音量") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Slider(
                            value = volume.toFloat(),
                            valueRange = 0f..150f,
                            onValueChange = { onVolume(it.roundToInt()) },
                            colors = SliderDefaults.colors(
                                thumbColor = Color.White,
                                activeTrackColor = MaterialTheme.colorScheme.primary,
                                inactiveTrackColor = Color.White.copy(alpha = 0.26f),
                            ),
                            modifier = Modifier.weight(1f).height(20.dp),
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            volume.toString(),
                            color = Color.White.copy(alpha = 0.8f),
                            fontSize = 12.sp,
                            modifier = Modifier.width(30.dp),
                        )
                    }
                    SwitchRow("静音", muted) { onMute(it) }
                }

                if (subTracks.isNotEmpty() || audioTracks.isNotEmpty()) {
                    PanelSection("字幕") {
                        SwitchRow("显示字幕", subtitleVisible) { onSubtitle(it) }
                        subTracks.forEach { track ->
                            PanelChoiceRow(
                                text = track.display("字幕轨"),
                                selected = track.selected,
                            ) { onSubtitleTrack(if (track.selected) -1 else track.id) }
                        }
                    }
                }

                if (audioTracks.size > 1) {
                    PanelSection("音轨") {
                        audioTracks.forEach { track ->
                            PanelChoiceRow(
                                text = track.display("音轨"),
                                selected = track.selected,
                            ) { onAudioTrack(track.id) }
                        }
                    }
                }

                PanelSection("解码") {
                    SwitchRow("硬件解码", hwdec) { onHwdec(it) }
                }

                PanelSection("其他") {
                    PlayerTextChip(label = "截图保存", onClick = onScreenshot)
                }

                Spacer(Modifier.height(20.dp))
                Text(
                    "快捷键",
                    color = Color.White.copy(alpha = 0.55f),
                    fontSize = 11.sp,
                    modifier = Modifier.padding(bottom = 6.dp),
                )
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    SHORTCUT_HINTS.forEach { hint ->
                        Text(
                            hint,
                            color = Color.White.copy(alpha = 0.42f),
                            fontSize = 11.sp,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PanelSection(title: String, content: @Composable () -> Unit) {
    Column(modifier = Modifier.padding(bottom = 18.dp)) {
        Text(
            title,
            color = Color.White.copy(alpha = 0.55f),
            fontSize = 11.sp,
            modifier = Modifier.padding(bottom = 8.dp),
        )
        content()
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = Color.White, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun PanelChoiceRow(text: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) Color.White.copy(alpha = 0.14f) else Color.Transparent)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text,
            color = if (selected) Color.White else Color.White.copy(alpha = 0.72f),
            fontSize = 13.sp,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (selected) {
            Text("✓", color = MaterialTheme.colorScheme.primary, fontSize = 13.sp)
        }
    }
}

/* ------------------------------------------------------------------ 错误卡 */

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
            Text(
                "无法播放",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.error,
            )
            Text(message, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TextButton(onClick = {
                    runCatching { Desktop.getDesktop().browse(URI(url)) }
                }) { Text("用系统浏览器播放") }
                TextButton(onClick = onClose) { Text("返回") }
            }
        }
    }
}

/* ------------------------------------------------------------------ 工具 */

/** 指针移动就唤醒控制条（桌面习惯：鼠标一动就出控制条）。 */
@OptIn(ExperimentalComposeUiApi::class)
private fun Modifier.pointerMove(onMove: () -> Unit): Modifier =
    this.onPointerEvent(PointerEventType.Move) { onMove() }

private fun formatTime(ms: Long): String {
    val total = ms / 1000
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}

private fun formatSpeed(speed: Float): String {
    val rounded = (speed * 100).roundToInt() / 100f
    return if (kotlin.math.abs(rounded - rounded.toInt()) < 0.001f) {
        rounded.toInt().toString() + "x"
    } else {
        rounded.toString() + "x"
    }
}

private fun nextSpeed(current: Float): Float {
    val sorted = SPEED_OPTIONS.sorted()
    return sorted.firstOrNull { it > current + 0.01f } ?: sorted.first()
}

private fun aspectValueOf(name: String): String = when (name) {
    "16:9" -> "16:9"
    "4:3" -> "4:3"
    else -> "-1"
}

private fun screenshotPath(): String {
    val dir = java.io.File(System.getProperty("user.home"), "Pictures")
        .takeIf { it.isDirectory }
        ?: java.io.File(System.getProperty("java.io.tmpdir"))
    return java.io.File(dir, "avbox_" + System.currentTimeMillis() + ".png").absolutePath
}

private const val CONTROLS_AUTO_HIDE_MS = 3500L
private const val SEEK_STEP_MS = 10_000L

private val SHORTCUT_HINTS = listOf(
    "空格　播放 / 暂停",
    "← →　后退 / 前进 10 秒",
    "↑ ↓　音量 +5 / -5",
    "F　全屏　　N / B　下一集 / 上一集",
    "鼠标双击画面　全屏　单击　显示 / 隐藏控制条",
    "Esc　关闭面板 / 退出播放",
)

private const val ASPECT_AUTO = "自动"
private const val ASPECT_FILL = "铺满"
private val ASPECT_OPTIONS = listOf(ASPECT_AUTO, "16:9", "4:3", ASPECT_FILL)

private val SPEED_OPTIONS = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f, 3.0f)

/** Compose 外部回调的转发槽（listener 在 remember 里创建，无法直接持有 state）。 */
private class TickHolder {
    var onTick: ((MpvSnapshot) -> Unit)? = null
}

/** mpv 事件转发槽。 */
private class EndFileHolder {
    var onError: ((Int) -> Unit)? = null
    var onEof: (() -> Unit)? = null
}
