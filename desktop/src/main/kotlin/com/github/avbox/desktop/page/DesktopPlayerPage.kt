package com.github.avbox.desktop.page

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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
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
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.github.avbox.desktop.data.DesktopSourceClient
import com.github.avbox.desktop.danmaku.DanmuItem
import com.github.avbox.desktop.danmaku.DesktopDanmaku
import com.github.avbox.desktop.player.DesktopMpvPlayer
import com.github.avbox.desktop.player.MpvFrameSink
import com.github.avbox.desktop.player.MpvKernelListener
import com.github.avbox.desktop.player.MpvLibrary
import com.github.avbox.desktop.player.MpvRenderHost
import com.github.avbox.desktop.player.MpvSnapshot
import com.github.avbox.desktop.player.MpvTrack
import com.github.avbox.osc.bean.SourceBean
import com.github.avbox.osc.bean.VodInfo
import com.github.avbox.osc.data.HistoryWriter
import com.github.avbox.osc.data.PlaybackProgress
import com.github.avbox.osc.data.WatchProgressStore
import com.github.avbox.osc.player.core.PlayState
import com.github.avbox.osc.player.effect.PictureEffectUnavailableReason
import com.github.avbox.osc.player.effect.PicturePreset
import com.github.avbox.osc.player.effect.PictureProfile
import com.github.avbox.osc.player.effect.anime4k.Anime4kMode
import com.github.avbox.osc.player.gesture.VideoGestureActions
import com.github.avbox.osc.player.gesture.VideoGestureHandler
import com.github.avbox.osc.player.gesture.VideoGestureSession
import com.github.avbox.osc.player.state.DanmuSettingSheetState
import com.github.avbox.osc.player.state.ParamsChoice
import com.github.avbox.osc.player.state.ParamsSheetState
import com.github.avbox.osc.player.state.PictureParamsState
import com.github.avbox.osc.player.state.PlayerActions
import com.github.avbox.osc.player.state.PlayerUiState
import com.github.avbox.osc.player.state.SelectDialogState
import com.github.avbox.osc.ui.player.PlayerLoadingLayer
import com.github.avbox.osc.ui.player.PlayerParamsSheet
import com.github.avbox.osc.ui.player.PlayerSeekHint
import com.github.avbox.osc.ui.player.PlayerSelectDialog
import com.github.avbox.osc.ui.player.PlayerSlideHint
import com.github.avbox.osc.ui.player.PlayerSpeedBoostHint
import com.github.avbox.osc.ui.player.PlayerTipLayer
import com.github.avbox.osc.ui.player.playerDim
import com.github.avbox.osc.ui.player.videoGestureLayer
import com.github.avbox.osc.ui.platform.PlatformToast
import com.github.avbox.osc.util.DanmuSettingsState
import com.github.avbox.ui.resources.Res
import com.github.avbox.ui.resources.player_ic_play
import org.jetbrains.compose.resources.painterResource
import java.awt.Desktop
import java.net.URI
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 桌面端播放页：libmpv software render → [MpvFrameSink] 位图，绘制阶段 `drawImage` 直显。
 *
 * UI 与本仓库手机版播放器同构：顶栏（关闭 / 标题 / 分辨率 / 字幕音轨 / 全屏）、
 * 底部进度胶囊 + 传输键（后退 10s / 播放暂停 / 前进 10s / 上一集 / 下一集）+ 选集 / 参数、
 * 共享参数面板、轨道选择弹层、信息 OSD、鼠标手势（单击控制条、双击全屏、横向拖动进度、长按倍速）。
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
    vodInfo: VodInfo? = null,
    onClose: () -> Unit,
    fullscreen: Boolean = false,
    onToggleFullscreen: (() -> Boolean)? = null,
) {
    val ui = remember { PlayerUiState() }
    val controller = remember { DesktopPlayerController(ui) }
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
    var danmakuItems by remember { mutableStateOf<List<DanmuItem>>(emptyList()) }
    // 站点 play 返回的弹幕地址：重新加载 / 修改自动搜索时复用，避免重新解析直链
    var danmakuInline by remember { mutableStateOf<String?>(null) }
    var danmuSearchOpen by remember { mutableStateOf(false) }

    // UI 状态
    val lastInteractionAt =
        remember { java.util.concurrent.atomic.AtomicLong(System.currentTimeMillis()) }
    // 观看进度节流：mpv tick 很密，5 秒落一次即可（与手机端采样节奏一致）
    val lastProgressAt = remember { AtomicLong(0L) }
    var lastPointerX by remember { mutableFloatStateOf(Float.NaN) }
    var lastPointerY by remember { mutableFloatStateOf(Float.NaN) }
    var resolving by remember { mutableStateOf(false) }
    var resolveError by remember { mutableStateOf<String?>(null) }
    var playbackError by remember { mutableStateOf<String?>(null) }
    var aspect by remember { mutableStateOf(ASPECT_AUTO) }
    var hwdec by remember { mutableStateOf(true) }
    var tracks by remember { mutableStateOf<List<MpvTrack>>(emptyList()) }

    val scope = rememberCoroutineScope()
    // 键盘快捷键要落在播放页根节点上：focusable() 只是「可获焦」，不主动 request 就永远拿不到按键
    val focusRequester = remember { FocusRequester() }

    fun wake() {
        ui.updateControlsVisible(true)
        lastInteractionAt.set(System.currentTimeMillis())
    }

    fun playEpisode(index: Int) {
        if (index !in episodes.indices) return
        currentIndex = index
        // 换集也刷新观看记录，记录页的「看到第几集」才跟着走
        vodInfo?.let { vod ->
            val playing = vod.copy(
                playIndex = index,
                playNote = episodes.getOrNull(index)?.first.orEmpty(),
            )
            HistoryWriter.write(playing.sourceKey ?: source.key.orEmpty(), playing)
        }
        resolveError = null
        playbackError = null
        wake()
    }

    /** 重新解析本集弹幕：设置里的颜色/时间轴/自动搜索改动后由弹幕面板触发。 */
    fun reloadDanmaku() {
        scope.launch {
            danmakuItems = emptyList()
            danmakuItems = DesktopDanmaku.resolve(
                inline = danmakuInline,
                title = title,
                episode = episodes.getOrNull(currentIndex)?.first.orEmpty(),
            )
        }
    }

    fun toggleFullscreen(): Boolean {
        wake()
        return onToggleFullscreen?.invoke() ?: false
    }

    val actions = controller.actions
    val gestureHandler = remember {
        VideoGestureHandler(
            actions = controller.gestureActions,
            longPressLockThresholdPx = 80f,
        )
    }

    // 组合期把最新状态/回调注入控制器（控制器本身不持有 Compose 状态）
    controller.player = player
    controller.snapshot = snapshot
    controller.currentIndex = currentIndex
    controller.episodeCount = episodeCount
    controller.episodes = episodes
    controller.wake = { wake() }
    controller.requestFocus = { runCatching { focusRequester.requestFocus() } }
    controller.onClose = onClose
    controller.toggleFullscreen = { toggleFullscreen() }
    controller.playEpisode = { playEpisode(it) }
    controller.aspect = aspect
    controller.hwdec = hwdec
    controller.setHwdec = {
        hwdec = it
        player?.setHwdec(it)
    }
    controller.openParams = {
        ui.openParamsSheet(
            paramsSheet(
                currentSpeed = snapshot?.speed ?: 1f,
                aspect = aspect,
                onSpeed = { speed ->
                    player?.setSpeed(speed)
                    wake()
                },
                onAspect = { option ->
                    aspect = option
                    player?.setAspectOverride(aspectValueOf(option))
                    player?.setPanscan(if (option == ASPECT_FILL) 1f else 0f)
                },
            ),
        )
    }
    controller.openDanmuSettings = {
        ui.dismissParamsSheet()
        ui.openDanmuSettingSheet(
            DanmuSettingSheetState(
                onOpenSearch = {
                    ui.dismissDanmuSettingSheet()
                    danmuSearchOpen = true
                },
                onReset = { reloadDanmaku() },
                onAutoSearchEnabled = { reloadDanmaku() },
                danmuShown = DanmuSettingsState.open,
                onShownChange = { DanmuSettingsState.open = it },
            ),
        )
    }
    controller.openTracks = { type ->
        val p = player
        if (p != null) {
            tracks = runCatching { p.readTracks() }.getOrDefault(emptyList())
            openTrackDialog(ui, tracks, type) { track ->
                when (type) {
                    "audio" -> p.setAudioTrack(track.id)
                    "sub" -> {
                        p.setSubtitleVisible(true)
                        p.setSubtitleTrack(track.id)
                    }
                }
                tracks = runCatching { p.readTracks() }.getOrDefault(emptyList())
            }
        }
    }
    controller.cycleSpeed = {
        val next = nextSpeed(snapshot?.speed ?: 1f)
        player?.setSpeed(next)
        wake()
    }
    controller.toggleOsd = {
        val next = !ui.infoOsdVisible
        ui.updateInfoOsdVisible(next)
        if (next) {
            fillInfoOsd(ui, title, snapshot, aspect, hwdec, controller.muted)
        }
        wake()
    }
    controller.screenshot = { player?.screenshot(screenshotPath()) }
    controller.muteToggle = {
        controller.muted = !controller.muted
        player?.setMuted(controller.muted)
        wake()
    }

    val danmuConfig = DanmuSettingsState.config

    LaunchedEffect(Unit) {
        ui.updateTitle(title)
        ui.updateControlsVisible(true)
        endFileHolder.onError = { playbackError = "播放失败（mpv error $it），可换线路/换集重试" }
        // 播完自动下一集（与 APP 一致）；最后一集停在结尾
        endFileHolder.onEof = {
            if (currentIndex < episodeCount - 1) playEpisode(currentIndex + 1)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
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
        tickHolder.onTick = { s ->
            snapshot = s
            controller.muted = s.muted
            updateUiFromSnapshot(ui, s)
            if (ui.infoOsdVisible) fillInfoOsd(ui, title, s, aspect, hwdec, s.muted)
            val playingUrl = episodes.getOrNull(currentIndex)?.second?.takeIf { it.isNotEmpty() } ?: url
            saveWatchProgress(s, vodInfo, currentIndex, episodes, playingUrl, lastProgressAt)
        }
        // 等首帧组合完成再请求焦点（太早 request 会抛 NotInitialized）
        withFrameNanos { }
        runCatching { focusRequester.requestFocus() }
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

    // 换集：invalidate 旧帧 → 站点 play 接口解析真实直链 → loadfile
    LaunchedEffect(player, currentUrl) {
        val p = player ?: return@LaunchedEffect
        sink.invalidate()
        resolveError = null
        playbackError = null
        resolving = true
        ui.updatePlayState(PlayState.PREPARING)
        when (val outcome = client.play(source, currentUrl, playFlag)) {
            is DesktopSourceClient.Outcome.Ok -> {
                p.load(outcome.value.url, outcome.value.headers, hls = outcome.value.isHls)
                resolving = false
                // 站点自带弹幕优先；没有就按设置自动搜索（网络请求，不阻塞起播）
                danmakuInline = outcome.value.danmaku
                danmakuItems = emptyList()
                val episodeLabel = episodes.getOrNull(currentIndex)?.first.orEmpty()
                danmakuItems = DesktopDanmaku.resolve(
                    inline = outcome.value.danmaku,
                    title = title,
                    episode = episodeLabel,
                )
            }

            is DesktopSourceClient.Outcome.Err -> {
                resolveError = outcome.message
                ui.updatePlayState(PlayState.ERROR)
                danmakuInline = null
                danmakuItems = emptyList()
            }
        }
        resolving = false
    }

    // 控制条自动隐藏：只用「真实交互时间」驱动，避免触控板/合成 Move 事件不断续命
    LaunchedEffect(Unit) {
        while (true) {
            delay(400)
            val idle = System.currentTimeMillis() - lastInteractionAt.get()
            if (ui.controlsVisible && !ui.overlayPanelOpen && idle >= CONTROLS_AUTO_HIDE_MS) {
                ui.updateControlsVisible(false)
                com.github.avbox.osc.util.AppLog.i("desktop-player auto-hide controls")
            }
        }
    }

    fun keyboardAction(key: Key): Boolean = when (key) {
        Key.Spacebar -> {
            actions.onPlayPauseClicked()
            true
        }

        Key.DirectionLeft -> {
            actions.onSeekRelative(-SEEK_STEP_MS)
            true
        }

        Key.DirectionRight -> {
            actions.onSeekRelative(SEEK_STEP_MS)
            true
        }

        Key.DirectionUp -> {
            controller.changeVolume(5)
            true
        }

        Key.DirectionDown -> {
            controller.changeVolume(-5)
            true
        }

        Key.Escape -> {
            // 先关面板，再退出播放
            if (ui.overlayPanelOpen) {
                ui.clearOverlays()
                wake()
                runCatching { focusRequester.requestFocus() }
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
            actions.onNextClicked()
            true
        }

        Key.B -> {
            actions.onPreClicked()
            true
        }

        Key.I -> {
            actions.onInfoOsdClicked()
            true
        }

        Key.M -> {
            controller.muteToggle()
            true
        }

        else -> false
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .videoGestureLayer(
                handler = gestureHandler,
                sessionProvider = { size, downY ->
                    VideoGestureSession(
                        inPlayback = snapshot?.paused != true,
                        canChangePosition = true,
                        enableInNormal = true,
                        fullScreen = fullscreen,
                        locked = false,
                        previewMode = false,
                        paused = snapshot?.paused == true,
                        gestureEnabled = true,
                        // 桌面端纵向滑动没有亮度语义，交给音量键/滚轮，避免误触
                        verticalSlidingDisabled = true,
                        width = size.width,
                        height = size.height,
                        screenWidth = displaySize.width,
                        edge = false,
                        fromTopBand = downY < size.height * 0.08f,
                    )
                },
                onTapPending = {
                    scope.launch {
                        delay(GESTURE_DOUBLE_TAP_MS)
                        gestureHandler.markSingleTapConfirmed()
                    }
                },
            )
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
            .onPointerEvent(PointerEventType.Move) { event ->
                val pos = event.changes.firstOrNull()?.position
                // 坐标没变就不算交互：Compose Desktop 在重绘/重聚焦时可能补发 Move
                if (pos != null && (pos.x != lastPointerX || pos.y != lastPointerY)) {
                    lastPointerX = pos.x
                    lastPointerY = pos.y
                    wake()
                }
            }
            .focusRequester(focusRequester)
            .onKeyEvent { event ->
                if (event.type == KeyEventType.KeyUp) keyboardAction(event.key) else false
            }
            .focusable(),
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
            Text(
                "缓冲中…",
                color = Color.White.copy(alpha = 0.7f),
                modifier = Modifier.align(Alignment.Center),
            )
        }

        val openError = openErrorHolder.value
        val failMessage = resolveError ?: playbackError ?: openError
        if (player == null || renderFailed || failMessage != null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                PlayerErrorCard(
                    message = failMessage
                        ?: if (player == null) "libmpv-2.dll 未找到（应与 AVBox.exe 同目录）"
                        else "视频渲染上下文创建失败（mpv_render_context_create）",
                    url = currentUrl,
                    onClose = onClose,
                )
            }
            return@Box
        }

        // 弹幕层：位置由 mpv tick 提供、帧间插值；拖动进度或缓冲时暂停推进
        if (danmuConfig.open && danmakuItems.isNotEmpty()) {
            val s = snapshot
            DesktopDanmakuOverlay(
                items = danmakuItems,
                positionMs = { snapshot?.positionMs ?: 0L },
                playing = s != null && !s.paused && !s.pausedForCache && !resolving && !ui.dragging,
            )
        }

        // 暂停时中央大播放键（与 APP 一致：控制条已隐藏才显示）
        if (ui.pauseOverlayVisible && !ui.overlayPanelOpen) {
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
                        wake()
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

        // 共享层：提示 / 手势反馈 / 加载 / 参数面板 / 选择弹层
        PlayerTipLayer(ui)
        PlayerSeekHint(ui)
        PlayerSlideHint(ui)
        PlayerSpeedBoostHint(ui, actions::onSpeedBoostLockClicked)
        PlayerLoadingLayer(ui)

        if (ui.infoOsdVisible) {
            DesktopPlayerInfoOsd(ui)
        }

        if (ui.controlsVisible || ui.overlayPanelOpen) {
            Box(Modifier.align(Alignment.TopCenter)) {
                DesktopPlayerTopBar(
                    state = ui,
                    actions = actions,
                    fullscreen = fullscreen,
                    onDanmuSettings = {
                        actions.onDanmuSettingClicked()
                        wake()
                    },
                    onToggleFullscreen = { toggleFullscreen() },
                )
            }
            Box(Modifier.align(Alignment.BottomCenter)) {
                DesktopPlayerBottomBar(
                    state = ui,
                    actions = actions,
                    onEpisodes = { actions.onEpisodeClicked() },
                    onParams = { actions.onParamsClicked() },
                )
            }
        }

        val sheet = ui.paramsSheet
        if (sheet != null) {
            val decodeChoice = ParamsChoice(
                options = listOf("硬件解码", "软件解码"),
                selected = if (hwdec) 0 else 1,
                onSelect = { if (it == 0 && !hwdec) controller.setHwdec(true) else if (it == 1 && hwdec) controller.setHwdec(false) },
            )
            PlayerParamsSheet(
                sheet = sheet,
                decodeChoice = decodeChoice,
                tab = ui.paramsTab,
                onTabSelected = ui::selectParamsTab,
                osdVisible = ui.infoOsdVisible,
                onToggleOsd = actions::onInfoOsdClicked,
                slideFromEnd = true,
                // 面板宽度跟随播放器缩放：全屏时 playerDim 会放大，固定 640dp 会让内容比例失衡
                panelMaxWidth = playerDim(640f),
                onDismiss = ui::dismissParamsSheet,
            )
        }

        // 弹幕设置：开关 / 自动搜索 / 颜色 / 速度 / 字号 / 行数 / 透明度 / 时间轴
        ui.danmuSettingSheet?.let { danmuSheet ->
            DesktopDanmuSheet(
                sheet = danmuSheet,
                itemCount = danmakuItems.size,
                onReload = { reloadDanmaku() },
                panelWidth = playerDim(560f),
                onDismiss = ui::dismissDanmuSettingSheet,
            )
        }

        // 在线弹幕手动搜索：选中后直接替换本集弹幕
        if (danmuSearchOpen) {
            DesktopDanmuSearchSheet(
                initialWord = vodInfo?.name ?: title.substringBefore("·"),
                onPick = { result ->
                    scope.launch {
                        val items = DesktopDanmaku.loadSearchResult(result)
                        if (items.isNotEmpty()) {
                            danmakuItems = items
                        } else {
                            PlatformToast.show("未获取到弹幕")
                        }
                    }
                },
                panelWidth = playerDim(560f),
                onDismiss = { danmuSearchOpen = false },
            )
        }

        ui.selectDialog?.let { dialog ->
            PlayerSelectDialog(
                dialogState = dialog,
                onDismiss = ui::dismissSelectDialog,
            )
        }
    }
}

/* ------------------------------------------------------------------ 控制层 */

private const val PROGRESS_SAVE_INTERVAL_MS = 5_000L

/**
 * 观看进度落库：百分比（首页/记录页的进度条）+ 集内位置（下次继续播放）。
 * 没有剧集快照（如从旧入口启动）时跳过，不影响播放。
 */
private fun saveWatchProgress(
    snapshot: MpvSnapshot,
    vodInfo: VodInfo?,
    index: Int,
    episodes: List<Pair<String, String>>,
    progressKey: String,
    lastAt: AtomicLong,
) {
    val vod = vodInfo ?: return
    val position = snapshot.positionMs
    val duration = snapshot.durationMs
    if (position <= 0 || duration <= 0) return
    val now = System.currentTimeMillis()
    val previous = lastAt.get()
    if (now - previous < PROGRESS_SAVE_INTERVAL_MS) return
    if (!lastAt.compareAndSet(previous, now)) return
    val playing = vod.copy(
        playIndex = index,
        playNote = episodes.getOrNull(index)?.first.orEmpty(),
    )
    PlaybackProgress.onProgress(playing, position.toInt(), duration.toInt())
    WatchProgressStore.save(WatchProgressStore.ownerOf(playing), progressKey, position, duration)
}

private fun updateUiFromSnapshot(ui: PlayerUiState, s: MpvSnapshot) {
    ui.updatePosition(s.positionMs.toInt())
    ui.updateDuration(s.durationMs.toInt())
    ui.updateBufferedPercent(
        if (s.durationMs > 0) {
            (s.cachedMs * 100 / s.durationMs).toInt().coerceIn(0, 100)
        } else {
            0
        },
    )
    ui.updateVideoSize(if (s.width > 0 && s.height > 0) s.width.toString() + "×" + s.height else "")
    ui.updatePlayState(
        when {
            s.eofReached -> PlayState.COMPLETED
            s.pausedForCache -> PlayState.BUFFERING
            s.paused -> PlayState.PAUSED
            else -> PlayState.PLAYING
        },
    )
    ui.updateSysTime(currentClock())
}

private fun fillInfoOsd(
    ui: PlayerUiState,
    title: String,
    snapshot: MpvSnapshot?,
    aspect: String,
    hwdec: Boolean,
    muted: Boolean,
) {
    val s = snapshot
    ui.updateInfoOsdLeft(
        listOf(
            "标题" to title,
            "分辨率" to if (s != null && s.width > 0) s.width.toString() + "×" + s.height else "-",
            "进度" to (formatTime(s?.positionMs ?: 0L) + " / " + formatTime(s?.durationMs ?: 0L)),
            "倍速" to formatSpeed(s?.speed ?: 1f),
            "音量" to ((s?.volume ?: 100).toString() + if (muted) "（静音）" else ""),
            "缓冲" to ((s?.cachedMs ?: 0L) / 1000L).toString() + "s",
        ),
    )
    ui.updateInfoOsdRight(
        listOf(
            "播放器" to "libmpv",
            "画面比例" to aspect,
            "解码" to if (hwdec) "硬件" else "软件",
            "字幕" to if (s?.subtitleVisible == true) "开" else "关",
            "状态" to if (s?.paused == true) "暂停" else "播放",
        ),
    )
    ui.updateInfoOsdFooter(null)
}

private fun paramsSheet(
    currentSpeed: Float,
    aspect: String,
    onSpeed: (Float) -> Unit,
    onAspect: (String) -> Unit,
): ParamsSheetState {
    return ParamsSheetState(
        speed = ParamsChoice(
            options = SPEED_OPTIONS.map(::formatSpeed),
            selected = SPEED_OPTIONS.indexOfFirst { kotlin.math.abs(it - currentSpeed) < 0.01f }
                .coerceAtLeast(0),
            onSelect = { index -> onSpeed(SPEED_OPTIONS[index]) },
        ),
        player = ParamsChoice(
            options = listOf("内置 libmpv"),
            selected = 0,
            onSelect = {},
        ),
        scale = ParamsChoice(
            options = ASPECT_OPTIONS,
            selected = ASPECT_OPTIONS.indexOf(aspect).coerceAtLeast(0),
            onSelect = { index -> onAspect(ASPECT_OPTIONS[index]) },
        ),
        picture = PictureParamsState(
            preset = PicturePreset.Original,
            tuning = PictureProfile.OFF,
            unavailableReason = PictureEffectUnavailableReason.DecoderUnsupported,
            anime4kTierText = "",
            anime4kEnabled = false,
            anime4kUnavailable = true,
            anime4kSharpen = 0f,
            anime4kDeblur = false,
            anime4kMode = Anime4kMode.Anime,
            comparing = false,
            onAnime4kToggled = {},
            onAnime4kSharpenChanged = {},
            onAnime4kDeblurToggled = {},
            onAnime4kModeChanged = {},
            onPresetSelected = {},
            onTuningChanged = {},
            onReset = {},
            onCompareChanged = {},
        ),
        timeStartText = formatTime(0L),
        timeEndText = formatTime(0L),
        onSetTimeStart = {},
        onSetTimeEnd = {},
        onResetTime = {},
        onSearchDanmu = null,
        onSleepTimer = null,
        onDownloadClicked = null,
    )
}

private fun openTrackDialog(
    ui: PlayerUiState,
    tracks: List<MpvTrack>,
    type: String,
    onSelect: (MpvTrack) -> Unit,
) {
    val filtered = tracks.filter { it.type == type }
    if (filtered.isEmpty()) return
    val tip = when (type) {
        "audio" -> "音轨"
        "sub" -> "字幕"
        else -> "轨道"
    }
    val labels = filtered.map { it.display(tip) }
    val selected = filtered.indexOfFirst { it.selected }.coerceAtLeast(0)
    ui.openSelectDialog(
        SelectDialogState(
            tip = tip,
            items = labels,
            defaultIndex = selected,
            onSelected = { index -> filtered.getOrNull(index)?.let(onSelect) },
        ),
    )
}

/* ------------------------------------------------------------------ 控制器 */

private class DesktopPlayerController(val ui: PlayerUiState) {

    var player: DesktopMpvPlayer? = null
    var snapshot: MpvSnapshot? = null
    var fullscreen: Boolean = false
    var currentIndex: Int = 0
    var episodeCount: Int = 0
    var episodes: List<Pair<String, String>> = emptyList()
    var hwdec: Boolean = true
    var wake: () -> Unit = {}
    var requestFocus: () -> Unit = {}
    var onClose: () -> Unit = {}
    var toggleFullscreen: () -> Boolean = { false }
    var playEpisode: (Int) -> Unit = {}
    var openParams: () -> Unit = {}
    var openDanmuSettings: () -> Unit = {}
    var openTracks: (String) -> Unit = {}
    var cycleSpeed: () -> Unit = {}
    var toggleOsd: () -> Unit = {}
    var screenshot: () -> Unit = {}
    var muteToggle: () -> Unit = {}
    var setHwdec: (Boolean) -> Unit = {}

    var aspect: String = ASPECT_AUTO
    var muted: Boolean = false

    private var speedBeforeBoost = 1f
    private var seekBaseMs = 0L
    private var lastSeekAt = 0L

    fun changeVolume(delta: Int) {
        val p = player ?: return
        val next = ((snapshot?.volume ?: 100) + delta).coerceIn(0, 150)
        p.setVolume(next)
        p.setMuted(false)
        muted = false
        wake()
    }

    val gestureActions = object : VideoGestureActions {
        override fun inPlayback(): Boolean = player != null

        override fun onSingleTap() {
            ui.updateControlsVisible(!ui.controlsVisible)
            if (ui.controlsVisible) wake()
            requestFocus()
        }

        override fun onDoubleTapAt(xFraction: Float) {
            toggleFullscreen()
        }

        override fun onLongPressStart() {
            speedBeforeBoost = snapshot?.speed ?: 1f
            player?.setSpeed(3f)
            ui.updateSpeedBoostVisible(true)
            ui.updateSpeedBoostValue(3f)
            ui.updateSpeedBoostLocked(false)
        }

        override fun onLongPressSpeedMove(totalDeltaX: Float) {
            val next = (3f + totalDeltaX / 240f).coerceIn(1f, 6f)
            player?.setSpeed(next)
            ui.updateSpeedBoostValue(next)
        }

        override fun onLongPressSpeedLock() {
            ui.updateSpeedBoostLocked(true)
        }

        override fun onLongPressEnd(locked: Boolean) {
            if (!locked) {
                player?.setSpeed(speedBeforeBoost)
                ui.updateSpeedBoostVisible(false)
            }
        }

        override fun onSeekPreview(totalDeltaX: Float) {
            val now = System.currentTimeMillis()
            if (now - lastSeekAt > 400L) {
                seekBaseMs = snapshot?.positionMs ?: 0L
            }
            lastSeekAt = now
            val duration = snapshot?.durationMs ?: 0L
            val target = (seekBaseMs + (totalDeltaX / 600f * 60_000L).toLong())
                .coerceIn(0L, if (duration > 0) duration else Long.MAX_VALUE)
            ui.updateDragging(true)
            ui.updateSeekPreviewPositionMs(target)
            ui.updateSeekHintVisible(true)
            ui.updateSeekHintForward(totalDeltaX >= 0f)
            ui.updateSeekHintText(formatTime(target))
        }

        override fun onSeekCommit() {
            val target = ui.seekPreviewPositionMs
            player?.seekTo(target)
            ui.updatePosition(target.toInt())
            ui.updateDragging(false)
            ui.updateSeekHintVisible(false)
            wake()
        }

        override fun onSeekCancel() {
            ui.updateDragging(false)
            ui.updateSeekHintVisible(false)
        }

        override fun onBrightnessSlide(totalDeltaY: Float) = Unit

        override fun onVolumeSlide(totalDeltaY: Float) = Unit
    }

    val actions = object : PlayerActions {
        override fun toggleControls() {
            ui.updateControlsVisible(!ui.controlsVisible)
        }

        override fun keepControlsAlive() = wake()

        override fun onNextClicked() {
            if (currentIndex < episodeCount - 1) playEpisode(currentIndex + 1)
        }

        override fun onPreClicked() {
            if (currentIndex > 0) playEpisode(currentIndex - 1)
        }

        override fun onPlayPauseClicked() {
            player?.setPaused(snapshot?.paused != true)
            wake()
        }

        override fun onScaleClicked() = onAspectStep()

        override fun onScaleLongClicked() = onAspectStep()

        override fun onSpeedClicked() = cycleSpeed()

        override fun onSpeedLongClicked() = cycleSpeed()

        override fun onPlayerClicked() = wake()

        override fun onPlayerLongClicked() = Unit

        override fun onTimeStartClicked() = Unit

        override fun onTimeStartLongClicked() = Unit

        override fun onTimeEndClicked() = Unit

        override fun onTimeEndLongClicked() = Unit

        override fun onTimeResetClicked() = Unit

        override fun onEpisodeClicked() {
            if (episodes.size <= 1) return
            val labels = episodes.mapIndexed { index, item ->
                item.first.ifBlank { (index + 1).toString() }
            }
            ui.openSelectDialog(
                SelectDialogState(
                    tip = "选集",
                    items = labels,
                    defaultIndex = currentIndex,
                    onSelected = { playEpisode(it) },
                ),
            )
            wake()
        }

        override fun onCastClicked() = Unit

        override fun onSubtitleClicked() = openTracks("sub")

        override fun onSubtitleLongClicked() = openTracks("sub")

        override fun onAudioTrackClicked() = openTracks("audio")

        override fun onVideoTrackClicked() = Unit

        override fun onDanmuSettingClicked() {
            openDanmuSettings()
        }

        override fun onDanmuSettingLongClicked() = onDanmuSettingClicked()

        override fun onDanmuSearchClicked() = Unit

        override fun onDanmuSearchLongClicked() = Unit

        override fun onRotateClicked() = Unit

        override fun onParamsClicked() {
            openParams()
            wake()
        }

        override fun onInfoOsdClicked() = toggleOsd()

        override fun onBackClicked() = onClose()

        override fun onLockClicked() = Unit

        override fun onParseSelected(position: Int) = Unit

        override fun onSeekStarted() {
            ui.updateDragging(true)
            ui.updateSeekPreviewPositionMs(snapshot?.positionMs ?: 0L)
        }

        override fun onSeekPreview(progress: Int) {
            val duration = snapshot?.durationMs ?: 0L
            val ms = (duration * (progress.coerceIn(0, 1000) / 1000f)).toLong()
            ui.updateSeekPreviewPositionMs(ms)
        }

        override fun onSeekFinished(progress: Int) {
            val duration = snapshot?.durationMs ?: 0L
            val ms = (duration * (progress.coerceIn(0, 1000) / 1000f)).toLong()
            player?.seekTo(ms)
            ui.updatePosition(ms.toInt())
            ui.updateDragging(false)
            wake()
        }

        override fun onSeekCancelled() {
            ui.updateDragging(false)
        }

        override fun onSeekStep(dir: Int) {
            val target = (snapshot?.positionMs ?: 0L) + dir * 10_000L
            player?.seekTo(target)
            wake()
        }

        override fun onSeekRelative(deltaMs: Long) {
            val target = (snapshot?.positionMs ?: 0L) + deltaMs
            player?.seekTo(target)
            wake()
        }

        override fun refreshSystemInfo() {
            ui.updateSysTime(currentClock())
        }

        override fun hideSeekHint() {
            ui.updateSeekHintVisible(false)
        }

        override fun hideSlideHint() {
            ui.updateSlideHintVisible(false)
        }
    }

    private fun onAspectStep() {
        val current = ASPECT_OPTIONS.indexOf(aspect).coerceAtLeast(0)
        val next = ASPECT_OPTIONS[(current + 1) % ASPECT_OPTIONS.size]
        aspect = next
        player?.setAspectOverride(aspectValueOf(next))
        player?.setPanscan(if (next == ASPECT_FILL) 1f else 0f)
        wake()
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

private fun currentClock(): String {
    val cal = java.util.Calendar.getInstance()
    return String.format(
        "%02d:%02d",
        cal.get(java.util.Calendar.HOUR_OF_DAY),
        cal.get(java.util.Calendar.MINUTE),
    )
}

private fun screenshotPath(): String {
    val dir = java.io.File(System.getProperty("user.home"), "Pictures")
        .takeIf { it.isDirectory }
        ?: java.io.File(System.getProperty("java.io.tmpdir"))
    return java.io.File(dir, "avbox_" + System.currentTimeMillis() + ".png").absolutePath
}

private const val CONTROLS_AUTO_HIDE_MS = 3500L
private const val SEEK_STEP_MS = 10_000L
private const val GESTURE_DOUBLE_TAP_MS = 300L

private const val ASPECT_AUTO = "自动"
private const val ASPECT_FILL = "铺满"
internal val ASPECT_OPTIONS = listOf(ASPECT_AUTO, "16:9", "4:3", ASPECT_FILL)
internal val SPEED_OPTIONS = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f, 3.0f)

/** Compose 外部回调的转发槽（listener 在 remember 里创建，无法直接持有 state）。 */
private class TickHolder {
    var onTick: ((MpvSnapshot) -> Unit)? = null
}

/** mpv 事件转发槽。 */
private class EndFileHolder {
    var onError: ((Int) -> Unit)? = null
    var onEof: (() -> Unit)? = null
}
