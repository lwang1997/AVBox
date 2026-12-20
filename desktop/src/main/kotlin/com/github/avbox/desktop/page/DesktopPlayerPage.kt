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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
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
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.github.avbox.desktop.data.DesktopDatabase
import com.github.avbox.desktop.data.DesktopDownloadManager
import com.github.avbox.desktop.data.DesktopM3u8Purifier
import com.github.avbox.desktop.data.DesktopMediaState
import com.github.avbox.desktop.data.DesktopProxy
import com.github.avbox.desktop.data.DesktopParseResolver
import com.github.avbox.desktop.data.DesktopSourceClient
import com.github.avbox.desktop.data.DesktopSubtitles
import com.github.avbox.desktop.danmaku.DanmuItem
import com.github.avbox.desktop.danmaku.DesktopDanmaku
import com.github.avbox.desktop.player.Anime4kRuntime
import com.github.avbox.desktop.player.DesktopMpvPlayer
import com.github.avbox.desktop.player.MpvFrameSink
import com.github.avbox.desktop.player.MpvKernelListener
import com.github.avbox.desktop.player.MpvLibrary
import com.github.avbox.desktop.player.MpvRenderHost
import com.github.avbox.desktop.player.MpvSnapshot
import com.github.avbox.desktop.player.MpvTrack
import com.github.avbox.osc.api.TheIntroDbApi
import com.github.avbox.osc.bean.DownloadKind
import com.github.avbox.osc.data.EpisodeMatcher
import com.github.avbox.osc.bean.DownloadRequest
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
import com.github.avbox.osc.player.effect.anime4k.Anime4kSettings
import com.github.avbox.osc.player.effect.anime4k.Anime4kStatus
import com.github.avbox.osc.player.effect.anime4k.Anime4kTier
import com.github.avbox.osc.player.gesture.VideoGestureActions
import com.github.avbox.osc.player.gesture.VideoGestureHandler
import com.github.avbox.osc.player.gesture.VideoGestureSession
import com.github.avbox.osc.player.state.DanmuSettingSheetState
import com.github.avbox.osc.player.state.IntroSkipEvaluator
import com.github.avbox.osc.player.state.ParamsChoice
import com.github.avbox.osc.player.state.PlaybackSettingsState
import com.github.avbox.osc.player.state.ParamsSheetState
import com.github.avbox.osc.player.state.PictureParamsState
import com.github.avbox.osc.player.state.PlayerActions
import com.github.avbox.osc.player.state.PlayerUiState
import com.github.avbox.osc.player.state.SelectDialogState
import com.github.avbox.osc.ui.player.PlayerLoadingLayer
import com.github.avbox.osc.ui.player.PlayerParamsSheet
import com.github.avbox.osc.ui.player.PlayerSeekHint
import com.github.avbox.osc.ui.player.PlayerSelectDialog
import com.github.avbox.osc.ui.player.PlayerSleepTimerBadge
import com.github.avbox.osc.ui.player.PlayerSlideHint
import com.github.avbox.osc.ui.player.PlayerSpeedBoostHint
import com.github.avbox.osc.ui.player.PlayerTipLayer
import com.github.avbox.osc.ui.player.playerDim
import com.github.avbox.osc.ui.player.videoGestureLayer
import com.github.avbox.osc.ui.platform.PlatformToast
import com.github.avbox.osc.ui.settings.UiSettingsState
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.DanmuSettingsState
import com.github.avbox.osc.util.KV
import com.github.avbox.osc.util.KVKeys
import com.github.avbox.ui.resources.Res
import com.github.avbox.ui.resources.player_ic_play
import org.jetbrains.compose.resources.painterResource
import java.awt.Desktop
import java.net.URI
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    localFile: Boolean = false,
    /** 直播直链：跳过站点 play 解析与弹幕，headers 直接交给 mpv。 */
    live: Boolean = false,
    liveHeaders: Map<String, String> = emptyMap(),
    onClose: () -> Unit,
    fullscreen: Boolean = false,
    onToggleFullscreen: (() -> Boolean)? = null,
    /** 画中画：同一窗口切换成小窗置顶，隐藏控制层，只保留视频与还原/关闭。 */
    pipMode: Boolean = false,
    onTogglePip: () -> Unit = {},
    /** 内嵌播放（主窗口内）没有独立窗口可缩，隐藏画中画入口。 */
    pipAvailable: Boolean = true,
    /** 音乐模式：进入播放器即显示歌词/音频界面。 */
    musicMode: Boolean = false,
    /** 自动切线路已经试过的线路（跨会话传递，防止来回切）。 */
    triedLineFlags: List<String> = emptyList(),
) {
    val ui = remember { PlayerUiState() }
    val controller = remember { DesktopPlayerController(ui) }
    val sink = remember { MpvFrameSink() }
    val openErrorHolder = remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    val tickHolder = remember { TickHolder() }
    val endFileHolder = remember { EndFileHolder() }
    // keep-open=yes 下 mpv 播到结尾只置 eof-reached、不发 end-file，
    // 所以「自动下一集」必须同时靠 tick 里的 eof-reached 边沿兜底；这个标志保证只触发一次
    val eofGuarded = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    val eofSeen = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    // 上一次 tick 的播放位置：用来识别快进/快退造成的跳变
    val lastTickPos = remember { java.util.concurrent.atomic.AtomicLong(-1L) }
    // 播放内核不在组合期创建：JNA 加载 libmpv + mpv_initialize 要几百毫秒，
    // 放在组合里会把窗口首帧一起卡住（表现为「点播放后好几秒才弹出播放器」）。
    var playerRef by remember { mutableStateOf<DesktopMpvPlayer?>(null) }
    var playerOpening by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        val startedAt = System.currentTimeMillis()
        // 内核创建要吃掉任何异常：否则组合停在「正在打开播放器…」且没有任何错误提示
        val created = withContext(Dispatchers.IO) {
            runCatching {
                DesktopMpvPlayer.open(
                    listener = object : MpvKernelListener {
                        override fun onTick(snapshot: MpvSnapshot) {
                            tickHolder.onTick?.invoke(snapshot)
                        }

                        override fun onEndFile(reason: Int, error: Int) {
                            if (reason == MpvLibrary.END_FILE_REASON_ERROR) {
                                endFileHolder.onError?.invoke(error)
                            } else if (reason == MpvLibrary.END_FILE_REASON_EOF) {
                                if (eofGuarded.compareAndSet(false, true)) endFileHolder.onEof?.invoke()
                            }
                        }

                        override fun onShutdown() {
                            if (openErrorHolder.value == null) openErrorHolder.value = "mpv 内核已退出"
                        }
                    },
                )
            }.onFailure {
                AppLog.e("echo-desktop", "mpv kernel open failed", it)
            }.getOrNull()
        }
        // 内核还在创建时窗口就被关掉：立刻回收，别把 mpv 实例和事件泵留在后台
        if (!isActive) {
            created?.close()
            return@LaunchedEffect
        }
        playerRef = created
        playerOpening = false
        AppLog.i(
            "echo-desktop mpv kernel ready in " + (System.currentTimeMillis() - startedAt) + "ms",
        )
    }
    // 组合期只读快照：后面的 null 判定能正常智能转换；跨帧回调统一读 playerRef
    val player = playerRef

    var currentIndex by remember { mutableIntStateOf(initialIndex.coerceAtLeast(0)) }
    val currentUrl = episodes.getOrNull(currentIndex)?.second?.takeIf { it.isNotEmpty() } ?: url
    val episodeCount = episodes.size

    // 渲染状态
    // frameTick 只允许在绘制阶段读：它在组合期被读一次就会让整页每秒重组 60 次
    var frameTick by remember { mutableIntStateOf(0) }
    var hasFrame by remember { mutableStateOf(false) }
    val openedAt = remember { System.currentTimeMillis() }
    var displaySize by remember { mutableStateOf(IntSize.Zero) }
    var snapshot by remember { mutableStateOf<MpvSnapshot?>(null) }
    var renderHost by remember { mutableStateOf<MpvRenderHost?>(null) }
    var renderFailed by remember { mutableStateOf(false) }
    var danmakuItems by remember { mutableStateOf<List<DanmuItem>>(emptyList()) }
    // mpv 里真正加载的是哪一集：换集解析/起播这段时间 tick 报的还是上一集的位置，
    // 拿它去写进度会让新一集「继承」上一集的位置。null = 正在换集。
    var loadedEpisode by remember { mutableStateOf<Int?>(null) }
    // 视频真正开始推进（position 有前进）后才允许画弹幕：起播/续播时 mpv 会先报 0
    // 再跳到续播点，弹幕层会跟着来回回退，看起来就是抖。
    var playbackStarted by remember { mutableStateOf(false) }
    // 站点 play 返回的弹幕地址：重新加载 / 修改自动搜索时复用，避免重新解析直链
    var danmakuInline by remember { mutableStateOf<String?>(null) }
    // 站点 play 的请求头：弹幕地址若需要同源 UA/Referer，重载时继续复用
    var danmakuHeaders by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var danmuSearchOpen by remember { mutableStateOf(false) }
    var subtitleSearchOpen by remember { mutableStateOf(false) }

    // UI 状态
    val lastInteractionAt =
        remember { java.util.concurrent.atomic.AtomicLong(System.currentTimeMillis()) }
    // 观看进度节流：mpv tick 很密，5 秒落一次即可（与手机端采样节奏一致）
    val lastProgressAt = remember { AtomicLong(0L) }
    // 每个进度键只打一次「已保存」日志（诊断「有没有真的写进去」）
    val progressLoggedFor = remember { java.util.concurrent.atomic.AtomicReference<String?>(null) }
    var lastPointerX by remember { mutableFloatStateOf(Float.NaN) }
    var lastPointerY by remember { mutableFloatStateOf(Float.NaN) }
    // 全屏空闲时隐藏光标：用全透明自绘 cursor（CUSTOM_CURSOR 在部分驱动上会回落到箭头）
    var cursorHidden by remember { mutableStateOf(false) }
    val hiddenCursor = remember {
        val blank = java.awt.image.BufferedImage(16, 16, java.awt.image.BufferedImage.TYPE_INT_ARGB)
        PointerIcon(
            java.awt.Toolkit.getDefaultToolkit()
                .createCustomCursor(blank, java.awt.Point(0, 0), "avbox-hidden-cursor"),
        )
    }
    val fullscreenNow = rememberUpdatedState(fullscreen)
    var resolving by remember { mutableStateOf(false) }
    var resolveError by remember { mutableStateOf<String?>(null) }
    var playbackError by remember { mutableStateOf<String?>(null) }
    var aspect by remember { mutableStateOf(ASPECT_AUTO) }
    var hwdec by remember { mutableStateOf(true) }
    var tracks by remember { mutableStateOf<List<MpvTrack>>(emptyList()) }
    var inMusicMode by remember { mutableStateOf(musicMode) }
    var musicPlayMode by remember { mutableStateOf(com.github.avbox.desktop.data.DesktopMusicSettings.playMode) }
    var lyricSource by remember { mutableStateOf<String?>(null) }
    var lyricLines by remember { mutableStateOf<List<com.github.avbox.desktop.data.DesktopMusicLrc.Line>>(emptyList()) }
    var lyricLoading by remember { mutableStateOf(false) }
    // 下一集预解析去重：同一下标只触发一次
    var preloadRequestedFor by remember { mutableIntStateOf(-1) }
    // 片头/片尾跳过：站点 st/et + TheIntroDB 社区时间轴
    val introEvaluator = remember { IntroSkipEvaluator() }
    var skipDecision by remember { mutableStateOf<IntroSkipEvaluator.Decision?>(null) }
    var skipCountdown by remember { mutableIntStateOf(0) }
    var playStSeconds by remember { mutableIntStateOf(0) }
    var playEtSeconds by remember { mutableIntStateOf(0) }
    // 片尾秒数只对同一集触发一次
    var etAppliedFor by remember { mutableStateOf<String?>(null) }
    // 画面预设 / 自定义调校（桌面用 mpv lavfi 滤镜链落地）
    var picturePreset by remember { mutableStateOf(PicturePreset.Original) }
    var pictureTuning by remember { mutableStateOf(PictureProfile.OFF) }
    // 睡眠定时（对齐 app 端：15/30/60/90 分钟、本集结束、关闭）
    var sleepTimerEndAtMs by remember { mutableStateOf(0L) }
    var sleepTimerEndOfEpisode by remember { mutableStateOf(false) }

    /** 自动开启判定：低分辨率且设置里开了自动（尺寸未知时不开）。 */
    fun anime4kAutoEligible(): Boolean {
        val s = snapshot ?: return false
        if (s.width <= 0 || s.height <= 0) return false
        return Anime4kSettings.autoEnabled() &&
            maxOf(s.width, s.height) <= Anime4kSettings.autoMaxWidth()
    }

    /** 把当前会话/设置同步给 mpv 的 glsl-shaders（只有 GPU 渲染才生效）。 */
    fun syncAnime4k() {
        val p = playerRef ?: return
        Anime4kRuntime.apply(
            p,
            active = renderHost?.isGpu == true &&
                !Anime4kStatus.sessionDisabled &&
                (Anime4kStatus.sessionForced || anime4kAutoEligible()),
        )
    }

    val scope = rememberCoroutineScope()
    // 键盘快捷键要落在播放页根节点上：focusable() 只是「可获焦」，不主动 request 就永远拿不到按键
    val focusRequester = remember { FocusRequester() }

    fun wake() {
        ui.updateControlsVisible(true)
        lastInteractionAt.set(System.currentTimeMillis())
        // 任何真实交互都立刻把光标放出来
        if (cursorHidden) cursorHidden = false
    }

    /**
     * 观看进度键：网盘源的「剧集地址」是带 `expires/sign` 的临时直链，每集每次解析都不同，
     * 直接拿 URL 当键会永远读不到上次的进度（表现为每次点播放都从头开始）。
     * 这里改用「站点 + 影片 + 集名」这种跨会话稳定的身份。
     */
    fun progressKeyOf(index: Int): String {
        val vodKey = vodInfo?.id?.takeIf { it.isNotBlank() } ?: title
        return "desktop-ep|" + source.key.orEmpty() + "|" + vodKey + "|" + index
    }

    /** 时间标记：与观看进度同源 key，跨会话保留（对齐 app 端 playerConfig 的 st/et）。 */
    fun timeMarkKey(): String = "desktop.time_mark." + progressKeyOf(currentIndex)

    fun timeMark(key: String): Int = KV.get(timeMarkKey() + "." + key, 0).coerceAtLeast(0)

    fun setTimeMark(key: String, seconds: Int) {
        KV.put(timeMarkKey() + "." + key, if (seconds <= 0) null else seconds)
        wake()
    }

    fun markTimeStart() {
        val s = snapshot ?: return
        if (s.durationMs <= 0 || s.positionMs > s.durationMs / 2) {
            PlatformToast.show("请在视频前半段设置起点")
            return
        }
        setTimeMark("st", (s.positionMs / 1000).toInt())
    }

    fun markTimeEnd() {
        val s = snapshot ?: return
        if (s.durationMs <= 0 || s.positionMs < s.durationMs / 2) {
            PlatformToast.show("请在视频后半段设置终点")
            return
        }
        setTimeMark("et", ((s.durationMs - s.positionMs) / 1000).toInt())
    }

    fun resetTimeMarks() {
        setTimeMark("st", 0)
        setTimeMark("et", 0)
    }

    fun timeMarkText(seconds: Int): String = if (seconds <= 0) "" else formatTime(seconds * 1000L)

    /** 画面预设改动即刻作用到 mpv；内核还没建好时由 LaunchedEffect(player) 补一次。 */
    fun applyPictureProfile() {
        playerRef?.setPictureProfile(pictureTuning)
    }

    fun openSleepTimerDialog() {
        ui.openSelectDialog(
            SelectDialogState(
                tip = "睡眠定时",
                items = SLEEP_TIMER_MINUTES.map { "$it 分钟后" } + listOf("本集播放完", "关闭定时"),
                defaultIndex = -1,
                onSelected = { index ->
                    when {
                        index in SLEEP_TIMER_MINUTES.indices -> {
                            val minutes = SLEEP_TIMER_MINUTES[index]
                            sleepTimerEndAtMs = monotonicMs() + minutes * 60_000L
                            sleepTimerEndOfEpisode = false
                            ui.updateSleepTimerEndOfEpisode(false)
                        }
                        index == SLEEP_TIMER_MINUTES.size -> {
                            sleepTimerEndAtMs = 0L
                            sleepTimerEndOfEpisode = true
                            ui.updateSleepTimerEndOfEpisode(true)
                            ui.updateSleepTimerRemainingMs(0L)
                        }
                        index == SLEEP_TIMER_MINUTES.size + 1 -> {
                            sleepTimerEndAtMs = 0L
                            sleepTimerEndOfEpisode = false
                            ui.clearSleepTimerState()
                        }
                    }
                },
            ),
        )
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
            // 详情页下次打开要落在这一集（同步 KV，不依赖历史库异步查询）
            DesktopLastEpisode.remember(playing.sourceKey ?: source.key, playing.id, index)
        }
        resolveError = null
        playbackError = null
        wake()
    }

    // 自动切线路：同一页面只触发一次；切过去后由新会话按 triedLineFlags 继续判断
    var lineSwitchTriggered by remember { mutableStateOf(false) }

    /** 播放/解析失败时按设置自动换下一条线路（优先同名同集）。 */
    fun tryAutoSwitchLine(reason: String) {
        if (lineSwitchTriggered) return
        if (!PlaybackSettingsState.config.autoSwitchLine) return
        if (live || localFile) return
        val vod = vodInfo ?: return
        val flags = EpisodeMatcher.lineFlagsInDisplayOrder(vod)
        if (flags.size <= 1) return
        val tried = (triedLineFlags + listOfNotNull(playFlag)).toSet()
        val next = flags.firstOrNull { it !in tried } ?: return
        val targetSeries = vod.seriesMap?.get(next) ?: return
        val currentSeries = vod.seriesMap?.get(playFlag)?.getOrNull(currentIndex)
        val targetIndex = EpisodeMatcher.sameEpisodeIndex(currentSeries, targetSeries, currentIndex)
        val targetUrl = targetSeries.getOrNull(targetIndex)?.url?.takeIf { it.isNotBlank() } ?: return
        lineSwitchTriggered = true
        AppLog.i("echo-desktop auto-switch line: $playFlag -> $next ($reason)")
        DesktopPlayerLauncher.open(
            PlayerLaunch(
                url = targetUrl,
                title = title,
                episodes = targetSeries.map { (it.name ?: "") to (it.url ?: "") },
                index = targetIndex,
                client = client,
                source = source,
                playFlag = next,
                vodInfo = vod.copy(playFlag = next, playIndex = targetIndex),
                music = inMusicMode,
                triedLineFlags = (tried + next).toList(),
            ),
        )
        PlatformToast.show("播放失败，已自动切换线路：$next")
    }

    /**
     * 接近结尾时提前解析下一集直链（直播/本地文件除外）。
     * 只做解析缓存，不预起播；失败静默，切集时仍走正常解析。
     */
    fun preloadNextIfNeeded(s: MpvSnapshot, index: Int) {
        if (live || localFile) return
        if (episodeCount <= 1 || s.durationMs <= 0) return
        val next = index + 1
        if (next > episodeCount - 1) return
        if (s.positionMs < s.durationMs - PRELOAD_WINDOW_MS) return
        if (preloadRequestedFor == next) return
        val nextUrl = episodes.getOrNull(next)?.second?.takeIf { it.isNotBlank() } ?: return
        preloadRequestedFor = next
        scope.launch {
            if (DesktopPreloadCache.get(source, nextUrl, playFlag) != null) return@launch
            val outcome = client.play(source, nextUrl, playFlag)
            if (outcome is DesktopSourceClient.Outcome.Ok) {
                DesktopPreloadCache.put(source, nextUrl, playFlag, outcome.value)
                com.github.avbox.osc.util.AppLog.i("echo-desktop preload ready next=" + next)
            }
        }
    }

    /** 重新解析本集弹幕：设置里的颜色/时间轴/自动搜索改动后由弹幕面板触发。 */
    fun reloadDanmaku() {
        scope.launch {
            danmakuItems = emptyList()
            danmakuItems = DesktopDanmaku.resolve(
                inline = danmakuInline,
                // 站点给的剧名常是「剧名·文件名」，检索用 vodInfo 里的干净剧名
                title = vodInfo?.name ?: title,
                episode = episodes.getOrNull(currentIndex)?.first.orEmpty(),
                headers = danmakuHeaders,
                forceRefresh = true,
                jarProxy = { params -> client.danmakuProxyBody(params) },
            )
        }
    }

    /** 下载当前集：重新解析直链后交给桌面下载引擎（支持 m3u8 与直链）。 */
    fun downloadCurrentEpisode() {
        val episode = episodes.getOrNull(currentIndex)
        val rawUrl = episode?.second?.takeIf { it.isNotBlank() } ?: currentUrl
        if (rawUrl.isBlank()) {
            PlatformToast.show("当前集没有可下载的地址")
            return
        }
        wake()
        scope.launch {
            val outcome = client.play(source, rawUrl, playFlag)
            val resolved = (outcome as? DesktopSourceClient.Outcome.Ok)?.value
            if (resolved == null) {
                PlatformToast.show((outcome as? DesktopSourceClient.Outcome.Err)?.message ?: "解析下载地址失败")
                return@launch
            }
            val id = DesktopDownloadManager.enqueue(
                DownloadRequest(
                    url = resolved.url,
                    headers = resolved.headers,
                    kindHint = if (resolved.isHls) DownloadKind.HLS else DownloadKind.PROGRESSIVE,
                    title = title,
                    fileName = null,
                    sourceKey = source.key.orEmpty(),
                    vodId = vodInfo?.id.orEmpty(),
                    vodName = title,
                    playFlag = playFlag,
                    episodeIndex = currentIndex,
                    episodeName = episode?.first,
                    rawSeriesUrl = rawUrl,
                ),
            )
            PlatformToast.show(if (id != null) "已加入下载" else "添加下载失败")
        }
    }

    fun toggleFullscreen(): Boolean {
        wake()
        return onToggleFullscreen?.invoke() ?: false
    }

    // —— 片头/片尾跳过 ——

    fun applyIntroSkip(decision: IntroSkipEvaluator.Decision) {
        skipDecision = null
        skipCountdown = 0
        when (decision.kind) {
            IntroSkipEvaluator.Kind.INTRO -> playerRef?.seekTo(decision.targetMs)
            // 片尾未给出精确终点（-1）时停在当前位置，等同手机端「暂停等待下一集」
            IntroSkipEvaluator.Kind.CREDITS ->
                if (decision.targetMs < 0) playerRef?.setPaused(true) else playerRef?.seekTo(decision.targetMs)
        }
    }

    fun cancelIntroSkip(decision: IntroSkipEvaluator.Decision) {
        introEvaluator.cancel(decision.kind)
        skipDecision = null
        skipCountdown = 0
    }

    /** 每个 tick 调用：先处理站点声明的片尾（et），再由判定器决定是否弹片头/片尾提示。 */
    fun handleIntroSkip(s: MpvSnapshot, playingUrl: String) {
        if (live || localFile || inMusicMode) return
        if (s.durationMs <= 0) return
        if (!PlaybackSettingsState.config.introDbEnabled) {
            if (skipDecision != null) {
                skipDecision = null
                skipCountdown = 0
            }
            return
        }
        // 站点声明的片尾秒数：到点直接按播完处理（最后一集则暂停）
        if (playEtSeconds > 0 && etAppliedFor != playingUrl &&
            s.positionMs >= s.durationMs - playEtSeconds * 1000L
        ) {
            etAppliedFor = playingUrl
            if (currentIndex < episodeCount - 1) {
                playEpisode(currentIndex + 1)
            } else {
                playerRef?.setPaused(true)
            }
            return
        }
        if (skipDecision != null) return
        val decision = introEvaluator.onPosition(s.positionMs, s.durationMs) ?: return
        skipDecision = decision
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
    controller.pipMode = pipMode
    controller.togglePip = onTogglePip
    controller.playEpisode = { playEpisode(it) }
    controller.aspect = aspect
    controller.hwdec = hwdec
    controller.setHwdec = {
        hwdec = it
        player?.setHwdec(it)
    }
    /** 重建参数面板状态：Anime4K 开关/档位改动后要立刻反映到面板上。 */
    fun openPlayerParamsSheet() {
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
                anime4k = Anime4kPanel(
                    available = renderHost?.isGpu == true,
                    enabled = renderHost?.isGpu == true &&
                        !Anime4kStatus.sessionDisabled &&
                        (Anime4kStatus.sessionForced || anime4kAutoEligible()),
                    tierText = anime4kTierLabel(Anime4kTier.current()),
                    sharpen = Anime4kSettings.sharpen(),
                    deblur = Anime4kSettings.deblur(),
                    mode = Anime4kMode.current(),
                    onToggle = { on ->
                        Anime4kStatus.sessionForced = on
                        Anime4kStatus.sessionDisabled = !on
                        syncAnime4k()
                        openPlayerParamsSheet()
                    },
                    onSharpen = { Anime4kSettings.setSharpen(it) },
                    onDeblur = { on ->
                        KV.put(KVKeys.ANIME4K_DEBLUR, on)
                        syncAnime4k()
                        openPlayerParamsSheet()
                    },
                    onMode = { mode ->
                        KV.put(KVKeys.ANIME4K_MODE, mode.name)
                        syncAnime4k()
                        openPlayerParamsSheet()
                    },
                ),
                // 与手机端一致：下载入口收进「更多」面板，本地文件/直播不显示
                onDownload = if (!localFile && !live) ({ downloadCurrentEpisode() }) else null,
                picturePreset = picturePreset,
                pictureTuning = pictureTuning,
                onPresetSelected = { preset ->
                    picturePreset = preset
                    if (preset != PicturePreset.Custom) pictureTuning = PictureProfile.of(preset)
                    applyPictureProfile()
                    openPlayerParamsSheet()
                },
                onTuningChanged = { tuning ->
                    // 不重建面板，否则滑块会被重置（与 app 端一致）
                    picturePreset = PicturePreset.Custom
                    pictureTuning = tuning
                    applyPictureProfile()
                },
                onResetPicture = {
                    picturePreset = PicturePreset.Original
                    pictureTuning = PictureProfile.OFF
                    applyPictureProfile()
                    openPlayerParamsSheet()
                },
                timeStartText = timeMarkText(timeMark("st")),
                timeEndText = timeMarkText(timeMark("et")),
                onSetTimeStart = {
                    markTimeStart()
                    openPlayerParamsSheet()
                },
                onSetTimeEnd = {
                    markTimeEnd()
                    openPlayerParamsSheet()
                },
                onResetTime = {
                    resetTimeMarks()
                    openPlayerParamsSheet()
                },
                onSearchDanmu = {
                    ui.dismissParamsSheet()
                    danmuSearchOpen = true
                },
                onSleepTimer = { openSleepTimerDialog() },
            ),
        )
    }

    controller.openParams = { openPlayerParamsSheet() }
    // 时间标记 / 弹幕搜索在 Composable 作用域实现，注入给控制器里的 PlayerActions
    controller.markTimeStart = { markTimeStart() }
    controller.markTimeEnd = { markTimeEnd() }
    controller.clearTimeStart = { setTimeMark("st", 0) }
    controller.clearTimeEnd = { setTimeMark("et", 0) }
    controller.resetTimeMarks = { resetTimeMarks() }
    controller.openDanmuSearch = { danmuSearchOpen = true }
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
            openTrackDialog(
                ui = ui,
                tracks = tracks,
                type = type,
                onSelect = { track ->
                    when (type) {
                        "audio" -> p.setAudioTrack(track.id)
                        "sub" -> {
                            p.setSubtitleVisible(true)
                            p.setSubtitleTrack(track.id)
                        }
                        "video" -> p.setVideoTrack(track.id)
                    }
                    tracks = runCatching { p.readTracks() }.getOrDefault(emptyList())
                },
                extraLabel = if (type == "sub") "在线搜索字幕…" else null,
                onExtra = { subtitleSearchOpen = true },
            )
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
            fillInfoOsd(
                ui, title, snapshot, aspect, hwdec, controller.muted,
                player, renderHost?.isGpu == true,
            )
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

    // 歌词懒加载：换歌/换集时随 play 返回的 lyric 地址一起刷新
    LaunchedEffect(lyricSource) {
        val source = lyricSource
        if (source.isNullOrBlank()) {
            lyricLines = emptyList()
            return@LaunchedEffect
        }
        lyricLoading = true
        lyricLines = com.github.avbox.desktop.data.DesktopMusicLrc.load(source)
        lyricLoading = false
    }

    // 纯音频（音乐源）：起播后画面尺寸仍为 0 且有时长 → 按设置自动进入歌词界面
    LaunchedEffect(snapshot?.width, snapshot?.height) {
        if (inMusicMode || musicMode) return@LaunchedEffect
        if (live) return@LaunchedEffect
        if (!UiSettingsState.config.musicAutoOpenPage) return@LaunchedEffect
        val current = snapshot ?: return@LaunchedEffect
        if (current.width > 0 || current.height > 0) return@LaunchedEffect
        // 给视频轨探测留出起播时间，避免慢加载的视频被误判成纯音频
        delay(1_500L)
        val stable = snapshot ?: return@LaunchedEffect
        if (stable.width > 0 || stable.height > 0) return@LaunchedEffect
        if (stable.positionMs <= 0L || stable.durationMs <= 0L) return@LaunchedEffect
        inMusicMode = true
    }

    // 标题跟随当前集：换集/自动下一集后左上角要跟着变，否则还显示开播那一集
    LaunchedEffect(currentIndex, title) {
        val label = episodes.getOrNull(currentIndex)?.first.orEmpty()
        val base = title.substringBeforeLast("·").ifBlank { title }
        ui.updateTitle(if (label.isBlank()) title else base + "·" + label)
    }

    LaunchedEffect(Unit) {
        ui.updateControlsVisible(true)
        endFileHolder.onError = {
            playbackError = "播放失败（mpv error $it），可换线路/换集重试"
            tryAutoSwitchLine("mpv error $it")
        }
        // 播完自动下一集（与 APP 一致）；音乐模式按单曲/列表/顺序处理
        endFileHolder.onEof = {
            if (sleepTimerEndOfEpisode) {
                sleepTimerEndAtMs = 0L
                sleepTimerEndOfEpisode = false
                ui.clearSleepTimerState()
                playerRef?.pause()
                PlatformToast.show("睡眠定时：本集已播完，停止播放")
            } else if (inMusicMode) {
                when (musicPlayMode) {
                    com.github.avbox.desktop.data.DesktopMusicPlayMode.SINGLE -> {
                        playerRef?.seekTo(0)
                        playerRef?.play()
                    }

                    com.github.avbox.desktop.data.DesktopMusicPlayMode.LIST -> {
                        if (episodeCount > 0) playEpisode((currentIndex + 1) % episodeCount)
                    }

                    com.github.avbox.desktop.data.DesktopMusicPlayMode.ORDER -> {
                        if (currentIndex < episodeCount - 1) playEpisode(currentIndex + 1)
                    }
                }
            } else if (currentIndex < episodeCount - 1) {
                playEpisode(currentIndex + 1)
            }
        }
    }

    // 睡眠定时：每秒刷新 OSD 剩余时间，到点暂停（与 app 端同行为）
    LaunchedEffect(sleepTimerEndAtMs) {
        if (sleepTimerEndAtMs <= 0L) return@LaunchedEffect
        while (isActive) {
            val remaining = sleepTimerEndAtMs - monotonicMs()
            if (remaining <= 0L) {
                playerRef?.pause()
                sleepTimerEndAtMs = 0L
                sleepTimerEndOfEpisode = false
                ui.clearSleepTimerState()
                PlatformToast.show("睡眠定时结束，已暂停播放")
                break
            }
            ui.updateSleepTimerRemainingMs(remaining)
            delay(1000L)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            renderHost?.close()
            playerRef?.close()
            Anime4kStatus.resetSession()
        }
    }

    LaunchedEffect(player) {
        val p = player ?: return@LaunchedEffect
        applyPictureProfile()
        // GLFW 隐藏窗口只能在主线程创建，不能挪到后台；但要等窗口首帧画完再建，
        // 否则照样会把「点播放 → 弹出播放器」卡在 GL 初始化上
        withFrameNanos { }
        withFrameNanos { }
        val startedAt = System.currentTimeMillis()
        // 渲染宿主创建失败（GL 上下文、驱动异常）也要显式标记失败，不能静默黑屏
        val host = runCatching { p.createRenderHost(sink) }.onFailure {
            AppLog.e("echo-desktop", "render host create failed", it)
        }.getOrNull()
        renderHost = host
        renderFailed = host == null
        // 渲染线程遇到不可恢复错误时（画面会定格），停播并显式降级提示，避免静默黑屏+后台出声
        host?.onFatal = {
            renderFailed = true
            runCatching { p.stop() }
        }
        AppLog.i(
            "echo-desktop render host ready in " + (System.currentTimeMillis() - startedAt) + "ms" +
                " gpu=" + (host?.isGpu == true),
        )
        // Anime4K 着色器首次启用要解压几十个文件到磁盘，一并挪到后台线程
        withContext(Dispatchers.IO) { syncAnime4k() }
    }

    // 视频尺寸到手后重新评估自动开启；尺寸变化（换集）也会走到这里
    LaunchedEffect(snapshot?.width, snapshot?.height) {
        syncAnime4k()
    }

    LaunchedEffect(Unit) {
        sink.onFrameReady = {
            frameTick++
            if (!hasFrame) {
                hasFrame = true
                AppLog.i(
                    "echo-desktop first frame after " + (System.currentTimeMillis() - openedAt) + "ms",
                )
            }
        }
        tickHolder.onTick = { s ->
            snapshot = s
            controller.muted = s.muted
            updateUiFromSnapshot(ui, s)
            if (ui.infoOsdVisible) {
                fillInfoOsd(
                    ui, title, s, aspect, hwdec, s.muted,
                    playerRef, renderHost?.isGpu == true,
                )
            }
            // loadedEpisode 为空表示正在换集：这期间的 tick 报的还是上一集的位置，不能写进度
            val loaded = loadedEpisode
            val pos = s.positionMs
            val prevPos = lastTickPos.getAndSet(pos)
            if (loaded != null && !s.pausedForCache) {
                if (prevPos >= 0 && kotlin.math.abs(pos - prevPos) > 1500L) {
                    // 快进/快退/续播定位：位置还在跳，弹幕层先不画，避免整层来回回退
                    playbackStarted = false
                } else if (pos > 0 && pos >= prevPos) {
                    playbackStarted = true
                }
            }
            // keep-open 下收不到 end-file：靠 eof-reached 的 false→true 边沿触发「本集播完」
            val eofNow = s.eofReached
            val eofPrev = eofSeen.getAndSet(eofNow)
            if (!eofNow) {
                eofGuarded.set(false)
            } else if (!eofPrev && s.durationMs > 0 && pos >= s.durationMs - 3000L &&
                eofGuarded.compareAndSet(false, true)
            ) {
                // 只在「位置确实到片尾」时才认，避免 stop/换集时 eof-reached 误触发连跳两集
                val onEof = endFileHolder.onEof
                if (onEof != null) javax.swing.SwingUtilities.invokeLater { onEof() }
            }
            val playingUrl =
                episodes.getOrNull(loaded ?: currentIndex)?.second?.takeIf { it.isNotEmpty() } ?: url
            // spider.jar 的 `http://127.0.0.1:9978/media` 读这里（duration 决定动漫/电视剧/电影）
            DesktopMediaState.progress(
                playing = !s.paused && !s.eofReached,
                speed = s.speed.toDouble(),
                durationMs = s.durationMs,
                positionMs = s.positionMs,
            )
            DesktopMediaState.meta(
                url = playingUrl,
                title = vodInfo?.name?.takeIf { it.isNotEmpty() } ?: title,
                artist = episodes.getOrNull(currentIndex)?.first.orEmpty(),
                artwork = vodInfo?.pic.orEmpty(),
            )
            val progressKey = progressKeyOf(loaded ?: currentIndex)
            val wrote = loaded != null &&
                saveWatchProgress(s, vodInfo, loaded, episodes, progressKey, lastProgressAt)
            if (wrote && progressLoggedFor.getAndSet(progressKey) != progressKey) {
                AppLog.i(
                    "echo-progress save key=" + progressKey + " pos=" + s.positionMs +
                        " dur=" + s.durationMs,
                )
            }
            preloadNextIfNeeded(s, loaded ?: currentIndex)
            handleIntroSkip(s, playingUrl)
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

    // —— 起播解析：与 mpv 内核创建并行跑，不再等内核初始化完才发网络请求 ——
    var prepareState by remember { mutableStateOf<PlayPrepare?>(null) }

    suspend fun resolvePlay(forUrl: String): PlayPrepare {
        // 优先用结尾预解析的缓存，省一次站点 play 往返；命中后同样回填弹幕/歌词
        val cached = DesktopPreloadCache.get(source, forUrl, playFlag)
        val outcome = cached?.let { DesktopSourceClient.Outcome.Ok(it) }
            ?: client.play(source, forUrl, playFlag)
        return when (outcome) {
            is DesktopSourceClient.Outcome.Ok -> {
                var result = outcome.value
                // 需要解析线路时，先把页面地址换成直链（失败则保留页面地址并给出错误）
                if (result.needParse) {
                    val resolved = DesktopParseResolver.resolve(result.url, source)
                    if (resolved == null) {
                        return PlayPrepare.Failed(
                            forUrl,
                            "该集需要解析线路，所有线路均未返回可播放地址",
                        )
                    }
                    result = result.copy(
                        url = resolved.url,
                        headers = result.headers + resolved.headers,
                        isHls = resolved.url.contains(".m3u8", ignoreCase = true),
                        needParse = false,
                    )
                }
                // m3u8 净化：只在开关开启且确实删掉广告段时改用本地清单，失败回落原始 URL
                val playUrl = if (result.isHls) {
                    DesktopM3u8Purifier.prepare(result.url, result.headers) ?: result.url
                } else {
                    result.url
                }
                PlayPrepare.Ready(forUrl, result, playUrl)
            }

            is DesktopSourceClient.Outcome.Err -> PlayPrepare.Failed(forUrl, outcome.message)
        }
    }

    LaunchedEffect(currentUrl, source, playFlag) {
        // 与手机端一致：面板的「本次播放」开关换片即清，随后按自动策略重新评估
        Anime4kStatus.resetSession()
        // 首次启用 Anime4K 要解压着色器，放后台，别卡在起播路径上
        withContext(Dispatchers.IO) { syncAnime4k() }
        resolveError = null
        playbackError = null
        danmakuHeaders = emptyMap()
        preloadRequestedFor = -1
        // 换集先清掉上一集的跳过提示与 st/et
        skipDecision = null
        skipCountdown = 0
        playStSeconds = 0
        playEtSeconds = 0
        ui.updatePlayState(PlayState.PREPARING)
        if (live || localFile) {
            // 直播 / 本地文件不需要站点解析，交给下面的加载流程
            prepareState = null
            return@LaunchedEffect
        }
        resolving = true
        prepareState = PlayPrepare.Loading(currentUrl)
        prepareState = resolvePlay(currentUrl)
    }

    // 换集：内核就绪 + 解析完成后再 loadfile（解析与内核创建并行，谁慢等谁）
    LaunchedEffect(player, currentUrl) {
        val p = player ?: return@LaunchedEffect
        // 换集先把上一集停下：否则解析/起播这几秒里上一集还在播，弹幕也跟着错位
        loadedEpisode = null
        playbackStarted = false
        lastTickPos.set(-1L)
        runCatching { p.stop() }
        sink.invalidate()
        if (live) {
            // 直播：currentUrl 就是频道流地址（通常 m3u8），headers 由频道配置携带
            val isHls = currentUrl.contains("m3u8", ignoreCase = true)
            p.load(currentUrl, liveHeaders, hls = isHls, httpProxy = DesktopProxy.mpvProxy())
            loadedEpisode = currentIndex
            danmakuInline = null
            danmakuItems = emptyList()
            lyricSource = null
            resolving = false
            return@LaunchedEffect
        }
        if (localFile) {
            // 本地文件：currentUrl 就是文件路径，不走站点 play 解析，也没有弹幕
            p.load(currentUrl, emptyMap(), hls = false, httpProxy = DesktopProxy.mpvProxy())
            loadedEpisode = currentIndex
            danmakuInline = null
            danmakuItems = emptyList()
            lyricSource = null
            resolving = false
            return@LaunchedEffect
        }
        // 等本集的解析结果（forUrl 校验：换集后旧结果直接丢弃，不会串集）
        val state = snapshotFlow { prepareState }
            .first { it != null && it.forUrl == currentUrl && it !is PlayPrepare.Loading }
        when (state) {
            is PlayPrepare.Failed -> {
                resolveError = state.message
                ui.updatePlayState(PlayState.ERROR)
                danmakuInline = null
                danmakuItems = emptyList()
                lyricSource = null
                resolving = false
                tryAutoSwitchLine("play resolve failed")
            }

            is PlayPrepare.Ready -> {
                val result = state.result
                val localSt = timeMark("st")
                val localEt = timeMark("et")
                playStSeconds = maxOf(result.stSeconds, localSt)
                playEtSeconds = maxOf(result.etSeconds, localEt)
                // 起播位置：与手机端同口径 —— 站点 st、本地标记与观看记录取较大值。
                // 不读记录的话，每次从详情页点播放都从头开始。
                val progressKey = progressKeyOf(currentIndex)
                WatchProgressStore.onPlayStart(progressKey)
                val savedMs = withContext(Dispatchers.IO) { WatchProgressStore.saved(progressKey) }
                val startMs = maxOf(playStSeconds * 1000L, savedMs)
                AppLog.i(
                    "echo-desktop resume key=" + progressKey + " start=" + startMs + "ms saved=" +
                        savedMs + "ms st=" + result.stSeconds + "s",
                )
                p.load(
                    state.playUrl,
                    result.headers,
                    startMs = startMs,
                    hls = result.isHls,
                    httpProxy = DesktopProxy.mpvProxy(),
                )
                loadedEpisode = currentIndex
                // 新的一集：重置片头判定，并按 TMDB 引用异步取社区时间轴（失败静默）
                val token = listOf(
                    source.key.orEmpty(),
                    vodInfo?.id.orEmpty(),
                    playFlag.orEmpty(),
                    currentIndex.toString(),
                    currentUrl,
                ).joinToString("|")
                introEvaluator.resetForEpisode(
                    token,
                    playStSeconds,
                    playEtSeconds,
                )
                val vod = vodInfo
                if (PlaybackSettingsState.config.introDbEnabled && vod != null && vod.tmdbId > 0) {
                    scope.launch {
                        val data = TheIntroDbApi.lookup(
                            vod.tmdbId,
                            vod.tmdbMediaType,
                            vod.tmdbSeason,
                            vod.tmdbEpisode,
                        )
                        if (data != null) introEvaluator.setTimestamps(token, data)
                    }
                }
                resolving = false
                // 站点自带弹幕优先；没有就按设置自动搜索（网络请求，不阻塞起播）
                danmakuInline = result.danmaku
                danmakuHeaders = result.headers
                lyricSource = result.lyric
                danmakuItems = emptyList()
                val episodeLabel = episodes.getOrNull(currentIndex)?.first.orEmpty()
                danmakuItems = DesktopDanmaku.resolve(
                    inline = result.danmaku,
                    title = vodInfo?.name ?: title,
                    episode = episodeLabel,
                    headers = result.headers,
                    jarProxy = { params -> client.danmakuProxyBody(params) },
                )
            }

            else -> Unit
        }
    }

    // 跳过提示倒计时：开启倒计时则 3 秒后自动执行，关闭则立即执行
    LaunchedEffect(skipDecision) {
        val decision = skipDecision
        if (decision == null) {
            skipCountdown = 0
            return@LaunchedEffect
        }
        if (!PlaybackSettingsState.config.introSkipCountdown) {
            applyIntroSkip(decision)
            return@LaunchedEffect
        }
        skipCountdown = INTRO_PROMPT_COUNTDOWN
        while (skipCountdown > 0) {
            delay(1_000L)
            if (skipDecision !== decision) return@LaunchedEffect
            skipCountdown -= 1
        }
        if (skipDecision === decision) applyIntroSkip(decision)
    }

    // 进出画中画：进入时收起控制层/弹层，退出时恢复正常控制条
    LaunchedEffect(pipMode) {
        if (pipMode) {
            ui.clearOverlays()
            ui.updateControlsVisible(false)
        } else {
            ui.updateControlsVisible(true)
            wake()
        }
    }

    // 控制条自动隐藏：只用「真实交互时间」驱动，避免触控板/合成 Move 事件不断续命
    LaunchedEffect(Unit) {
        while (true) {
            delay(400)
            val idle = System.currentTimeMillis() - lastInteractionAt.get()
            if (ui.overlayPanelOpen) {
                // 面板打开时保留作出交互的光标
                if (cursorHidden) cursorHidden = false
            } else if (idle >= CONTROLS_AUTO_HIDE_MS) {
                if (ui.controlsVisible) {
                    ui.updateControlsVisible(false)
                    com.github.avbox.osc.util.AppLog.i("desktop-player auto-hide controls")
                }
                // 全屏空闲隐藏鼠标，和手机端全屏行为一致；窗口模式下保留光标方便拖动窗口
                if (fullscreenNow.value && !cursorHidden) cursorHidden = true
            }
        }
    }

    // 退出全屏立刻恢复光标
    LaunchedEffect(fullscreen) {
        if (!fullscreen && cursorHidden) cursorHidden = false
    }

    /** 弹幕/字幕搜索里是文本框：除 Esc 外的按键都要让给输入框，否则打字会触发快捷键。 */
    fun textInputOverlayOpen(): Boolean = danmuSearchOpen || subtitleSearchOpen

    fun keyboardAction(key: Key): Boolean {
        if (textInputOverlayOpen()) {
            if (key != Key.Escape) return false
            // 输入类弹层：Esc 先关弹层
            if (danmuSearchOpen) danmuSearchOpen = false else subtitleSearchOpen = false
            return true
        }
        return when (key) {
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
                when {
                    // 全屏时 Esc 先退出全屏（最常按错的一步），其余情况再按层级收
                    fullscreen -> toggleFullscreen()
                    // 画中画下 Esc 还原窗口
                    pipMode -> onTogglePip()
                    // 参数/弹幕设置面板打开时先收起面板
                    ui.overlayPanelOpen -> {
                        ui.clearOverlays()
                        wake()
                        runCatching { focusRequester.requestFocus() }
                    }

                    else -> onClose()
                }
                true
            }

            Key.F -> {
                if (pipMode) onTogglePip() else toggleFullscreen()
                true
            }

            Key.P -> {
                onTogglePip()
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

            Key.L -> {
                inMusicMode = !inMusicMode
                true
            }

            else -> false
        }
    }

    /**
     * 窗口层按键入口：命中播放器热键时，按下就先消费（焦点若在控制条按钮上，
     * 避免按钮进入按下态并要求它抬手触发点击），抬手才真正执行，长按也不会连发。
     */
    fun keyboardEvent(event: KeyEvent): Boolean {
        val key = event.key
        if (textInputOverlayOpen() && key != Key.Escape) return false
        if (key !in PLAYER_HOT_KEYS) return false
        return when (event.type) {
            KeyEventType.KeyDown -> true
            KeyEventType.KeyUp -> keyboardAction(key)
            else -> false
        }
    }

    // 注册到窗口层：窗口的 onPreviewKeyEvent 优先分发，
    // 这样焦点落在控制条按钮上时空格/Esc 也不会被按钮吃掉
    val keyRouter = LocalPlayerKeyRouter.current
    val keyRouterOwner = remember { Any() }
    keyRouter?.register(keyRouterOwner) { event -> keyboardEvent(event) }
    DisposableEffect(keyRouter, keyRouterOwner) {
        onDispose { keyRouter?.unregister(keyRouterOwner) }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            // 全屏空闲时把光标一起藏掉（overrideDescendants 让控制条上的按钮也不显示箭头）
            .pointerHoverIcon(
                if (cursorHidden) hiddenCursor else PointerIcon.Default,
                overrideDescendants = cursorHidden,
            )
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
            .onKeyEvent { event -> keyboardEvent(event) }
            .focusable(),
    ) {
        if (!hasFrame) {
            Text(
                "AVBox",
                color = Color(0x22FFFFFF),
                style = MaterialTheme.typography.displayLarge,
                modifier = Modifier.align(Alignment.Center),
            )
        }

        val loading = resolving || loadedEpisode == null || snapshot?.pausedForCache == true
        if (loading) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.align(Alignment.Center),
            ) {
                CircularProgressIndicator(
                    color = Color.White.copy(alpha = 0.9f),
                    strokeWidth = 3.dp,
                    modifier = Modifier.size(44.dp),
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    if (resolving || loadedEpisode == null) "正在加载…" else "缓冲中…",
                    color = Color.White.copy(alpha = 0.8f),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }

        val openError = openErrorHolder.value
        val failMessage = resolveError ?: playbackError ?: openError
        // 内核还在后台创建：先给轻量占位，别把「正在初始化」误报成 dll 缺失
        if (player == null && playerOpening && failMessage == null) {
            Text(
                "正在打开播放器…",
                color = Color.White.copy(alpha = 0.7f),
                modifier = Modifier.align(Alignment.Center),
            )
            return@Box
        }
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

        // 弹幕层：位置由 mpv tick 提供、帧间插值；拖动进度或缓冲时暂停推进（画中画不显示）
        if (!pipMode && danmuConfig.open && danmakuItems.isNotEmpty() && playbackStarted) {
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
        PlayerSleepTimerBadge(ui) { openSleepTimerDialog() }

        // 片头/片尾跳过提示（右下角悬浮，倒计时结束自动执行）
        val intro = skipDecision
        if (!pipMode && intro != null) {
            val introLabel = if (intro.kind == IntroSkipEvaluator.Kind.INTRO) "跳过片头" else "跳过片尾"
            Row(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 24.dp, bottom = 96.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color.Black.copy(alpha = 0.72f))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { applyIntroSkip(intro) }
                    .padding(start = 16.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = introLabel + if (skipCountdown > 0) "  ${skipCountdown}s" else "",
                    color = Color.White,
                    style = MaterialTheme.typography.bodyMedium,
                )
                TextButton(onClick = { cancelIntroSkip(intro) }) {
                    Text("取消", color = Color.White.copy(alpha = 0.65f))
                }
            }
        }

        if (ui.infoOsdVisible) {
            DesktopPlayerInfoOsd(ui)
        }

        if (pipMode) {
            // 画中画浮层：还原 / 关闭，双击或 Esc 也可还原
            Row(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color.Black.copy(alpha = 0.55f))
                    .padding(horizontal = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PipIconButton(Icons.Filled.OpenInFull, "还原窗口") { onTogglePip() }
                PipIconButton(Icons.Filled.Close, "关闭播放") { onClose() }
            }
            Text(
                text = title,
                color = Color.White.copy(alpha = 0.85f),
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
            )
            Text(
                text = "双击还原",
                color = Color.White.copy(alpha = 0.6f),
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
            )
        }

        if (!pipMode && (ui.controlsVisible || ui.overlayPanelOpen)) {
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
                    onTogglePip = onTogglePip,
                    pipAvailable = pipAvailable,
                )
            }
            Box(Modifier.align(Alignment.BottomCenter)) {
                DesktopPlayerBottomBar(
                    state = ui,
                    actions = actions,
                    onEpisodes = { actions.onEpisodeClicked() },
                    onParams = { actions.onParamsClicked() },
                    liveMode = live,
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

        // 在线字幕搜索：下载到本地后交给 mpv 作为外部字幕轨
        if (subtitleSearchOpen) {
            DesktopSubtitleSearchDialog(
                initialQuery = vodInfo?.name ?: title.substringBefore("·"),
                panelWidth = playerDim(560f),
                onPick = { file ->
                    subtitleSearchOpen = false
                    scope.launch {
                        val dir = DesktopDatabase.dataDir()
                        if (dir == null) {
                            PlatformToast.show("字幕目录不可用")
                            return@launch
                        }
                        val result = DesktopSubtitles.download(file, dir)
                        val local = result.localFile
                        if (local != null) {
                            player?.addSubtitle(local.absolutePath)
                            player?.setSubtitleVisible(true)
                            PlatformToast.show("字幕已加载")
                        } else if (result.remoteUrl != null) {
                            // CDN 错误页兜底：让 mpv 直接在线加载远端字幕
                            player?.addSubtitle(result.remoteUrl)
                            player?.setSubtitleVisible(true)
                            PlatformToast.show("字幕已在线加载")
                        } else {
                            PlatformToast.show("字幕下载失败")
                        }
                    }
                },
                onDismiss = { subtitleSearchOpen = false },
            )
        }

        ui.selectDialog?.let { dialog ->
            PlayerSelectDialog(
                dialogState = dialog,
                onDismiss = ui::dismissSelectDialog,
                // 选集时直接定位到正在播放的那一集
                scrollToSelected = true,
                // 桌面端：右侧给一条可拖动的滚动条（集数多时鼠标滚轮太费劲）
                showScrollbar = true,
            )
        }

        // 音乐模式：全屏歌词层（覆盖视频与控制条），L 键或「返回视频」退出
        if (inMusicMode) {
            DesktopMusicOverlay(
                title = vodInfo?.name ?: title.substringBefore("·"),
                subtitle = episodes.getOrNull(currentIndex)?.first.orEmpty(),
                lyricLines = lyricLines,
                lyricLoading = lyricLoading,
                positionMs = snapshot?.positionMs ?: 0L,
                durationMs = snapshot?.durationMs ?: 0L,
                playing = snapshot?.paused != true,
                playMode = musicPlayMode,
                onTogglePlay = { player?.setPaused(snapshot?.paused != true) },
                onPrev = { if (currentIndex > 0) playEpisode(currentIndex - 1) },
                onNext = { if (currentIndex < episodeCount - 1) playEpisode(currentIndex + 1) },
                onSeek = { ms -> player?.seekTo(ms) },
                onCycleMode = {
                    musicPlayMode = musicPlayMode.next()
                    com.github.avbox.desktop.data.DesktopMusicSettings.playMode = musicPlayMode
                },
                onExitMusic = { inMusicMode = false },
            )
        }
    }
}

/** 画中画浮层小按钮：还原 / 关闭。 */
@Composable
private fun PipIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    onClick: () -> Unit,
) {
    IconButton(onClick = onClick, modifier = Modifier.size(32.dp)) {
        Icon(
            imageVector = icon,
            contentDescription = description,
            tint = Color.White,
            modifier = Modifier.size(16.dp),
        )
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
): Boolean {
    val vod = vodInfo ?: return false
    val position = snapshot.positionMs
    val duration = snapshot.durationMs
    if (position <= 0 || duration <= 0) return false
    val now = System.currentTimeMillis()
    val previous = lastAt.get()
    if (now - previous < PROGRESS_SAVE_INTERVAL_MS) return false
    if (!lastAt.compareAndSet(previous, now)) return false
    val playing = vod.copy(
        playIndex = index,
        playNote = episodes.getOrNull(index)?.first.orEmpty(),
    )
    PlaybackProgress.onProgress(playing, position.toInt(), duration.toInt())
    return WatchProgressStore.save(WatchProgressStore.ownerOf(playing), progressKey, position, duration)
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
    player: DesktopMpvPlayer?,
    gpu: Boolean,
) {
    val s = snapshot
    val codec = listOf(s?.videoCodec.orEmpty(), s?.pixelFormat.orEmpty())
        .filter { it.isNotBlank() }
        .joinToString(" · ")
        .ifBlank { "-" }
    val fpsText = s?.fps?.takeIf { it > 0.0 }
        ?.let { String.format(java.util.Locale.US, "%.3f fps", it) }
        ?: "-"
    val bitrateText = s?.videoBitrate?.takeIf { it > 0L }
        ?.let { String.format(java.util.Locale.US, "%.2f Mbps", it / 1_000_000.0) }
        ?: "-"
    val decoder = s?.hwdecCurrent?.takeIf { it.isNotBlank() && it != "no" }
    val decodeText = when {
        decoder != null -> "硬件 · $decoder"
        hwdec -> "软件（硬解回退）"
        else -> "软件"
    }
    ui.updateInfoOsdLeft(
        listOf(
            "标题" to title,
            "分辨率" to if (s != null && s.width > 0) s.width.toString() + "×" + s.height else "-",
            "编码" to codec,
            "帧率" to fpsText,
            "码率" to bitrateText,
            "色彩" to (s?.primaries?.takeIf { it.isNotBlank() } ?: "-"),
            "进度" to (formatTime(s?.positionMs ?: 0L) + " / " + formatTime(s?.durationMs ?: 0L)),
            "倍速" to formatSpeed(s?.speed ?: 1f),
            "缓冲" to ((s?.cachedMs ?: 0L) / 1000L).toString() + "s",
        ),
    )
    ui.updateInfoOsdRight(
        listOf(
            "播放器" to "libmpv",
            "渲染" to if (gpu) "GPU · OpenGL" else "软件 · rgb0",
            "解码" to decodeText,
            "增强" to anime4kInfoText(player),
            "着色器" to shaderChainText(player),
            "画面比例" to aspect,
            "音量" to ((s?.volume ?: 100).toString() + if (muted) "（静音）" else ""),
            "字幕" to if (s?.subtitleVisible == true) "开" else "关",
            "状态" to when {
                s?.eofReached == true -> "结束"
                s?.pausedForCache == true -> "缓冲中"
                s?.paused == true -> "暂停"
                else -> "播放"
            },
        ),
    )
    ui.updateInfoOsdFooter(null)
}

/** 增强是否生效的判定：GPU 渲染 → mpv 接受 glsl-shaders → 无 shader 错误。 */
private fun anime4kInfoText(player: DesktopMpvPlayer?): String {
    if (player == null) return "-"
    if (!player.gpuRenderActive) return "不可用（软件渲染）"
    if (player.glslShaderError) return "加载失败（见日志）"
    if (!player.glslShadersActive) return "关闭"
    val tier = Anime4kTier.current()
    val mode = Anime4kMode.current()
    val parts = mutableListOf("Anime4K", anime4kTierLabel(tier), if (mode == Anime4kMode.Anime) "动漫" else "真人")
    if (Anime4kSettings.effectiveDeblur(mode)) parts += "去模糊"
    return parts.joinToString(" · ")
}

private fun shaderChainText(player: DesktopMpvPlayer?): String = when {
    player == null -> "-"
    player.glslShaderError -> "编译失败"
    player.glslShadersActive -> "已加载 " + player.glslShaderCount + " 段"
    else -> "-"
}

/** 桌面端参数面板的 Anime4K 段：状态 + 回调（真正生效的是 mpv glsl-shaders）。 */
private class Anime4kPanel(
    val available: Boolean,
    val enabled: Boolean,
    val tierText: String,
    val sharpen: Float,
    val deblur: Boolean,
    val mode: Anime4kMode,
    val onToggle: (Boolean) -> Unit,
    val onSharpen: (Float) -> Unit,
    val onDeblur: (Boolean) -> Unit,
    val onMode: (Anime4kMode) -> Unit,
)

private fun anime4kTierLabel(tier: Anime4kTier): String = when (tier) {
    Anime4kTier.Light -> "轻量"
    Anime4kTier.Standard -> "标准"
    Anime4kTier.High -> "高"
    Anime4kTier.Ultra -> "极致"
    Anime4kTier.UpscaleOnly -> "仅超分"
}

private fun paramsSheet(
    currentSpeed: Float,
    aspect: String,
    onSpeed: (Float) -> Unit,
    onAspect: (String) -> Unit,
    anime4k: Anime4kPanel,
    onDownload: (() -> Unit)?,
    picturePreset: PicturePreset,
    pictureTuning: PictureProfile,
    onPresetSelected: (PicturePreset) -> Unit,
    onTuningChanged: (PictureProfile) -> Unit,
    onResetPicture: () -> Unit,
    timeStartText: String,
    timeEndText: String,
    onSetTimeStart: () -> Unit,
    onSetTimeEnd: () -> Unit,
    onResetTime: () -> Unit,
    onSearchDanmu: () -> Unit,
    onSleepTimer: () -> Unit,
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
            preset = picturePreset,
            tuning = pictureTuning,
            // 画面预设走 mpv lavfi，不依赖 GPU；Anime4K 的可用性单独在这一段里提示
            unavailableReason = PictureEffectUnavailableReason.None,
            anime4kTierText = anime4k.tierText,
            anime4kEnabled = anime4k.enabled,
            anime4kUnavailable = !anime4k.available,
            anime4kSharpen = anime4k.sharpen,
            anime4kDeblur = anime4k.deblur,
            anime4kMode = anime4k.mode,
            comparing = false,
            onAnime4kToggled = anime4k.onToggle,
            onAnime4kSharpenChanged = anime4k.onSharpen,
            onAnime4kDeblurToggled = anime4k.onDeblur,
            onAnime4kModeChanged = anime4k.onMode,
            onPresetSelected = onPresetSelected,
            onTuningChanged = onTuningChanged,
            onReset = onResetPicture,
            onCompareChanged = {},
            // mpv 用户着色器链路暂不支持左右分屏对比，隐藏入口避免误点
            compareSupported = false,
        ),
        timeStartText = timeStartText,
        timeEndText = timeEndText,
        onSetTimeStart = onSetTimeStart,
        onSetTimeEnd = onSetTimeEnd,
        onResetTime = onResetTime,
        onSearchDanmu = onSearchDanmu,
        onSleepTimer = onSleepTimer,
        onDownloadClicked = onDownload,
    )
}

private fun openTrackDialog(
    ui: PlayerUiState,
    tracks: List<MpvTrack>,
    type: String,
    onSelect: (MpvTrack) -> Unit,
    extraLabel: String? = null,
    onExtra: (() -> Unit)? = null,
) {
    val filtered = tracks.filter { it.type == type }
    if (filtered.isEmpty() && extraLabel == null) return
    val tip = when (type) {
        "audio" -> "音轨"
        "sub" -> "字幕"
        "video" -> "视频轨"
        else -> "轨道"
    }
    val labels = filtered.map { it.display(tip) }.toMutableList()
    if (extraLabel != null) labels.add(extraLabel)
    val selected = filtered.indexOfFirst { it.selected }.coerceAtLeast(0)
    ui.openSelectDialog(
        SelectDialogState(
            tip = tip,
            items = labels,
            // 没有字幕轨时不能把「在线搜索」设为默认项，否则点击会被当成选中当前项而无响应
            defaultIndex = if (filtered.isEmpty()) -1 else selected,
            onSelected = { index ->
                if (index in filtered.indices) {
                    filtered[index].let(onSelect)
                } else {
                    onExtra?.invoke()
                }
            },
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
    var pipMode: Boolean = false
    var togglePip: () -> Unit = {}
    var playEpisode: (Int) -> Unit = {}
    var openParams: () -> Unit = {}
    var markTimeStart: () -> Unit = {}
    var markTimeEnd: () -> Unit = {}
    var clearTimeStart: () -> Unit = {}
    var clearTimeEnd: () -> Unit = {}
    var resetTimeMarks: () -> Unit = {}
    var openDanmuSearch: () -> Unit = {}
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
            // 画中画没有控制条：单击直接播放/暂停
            if (pipMode) {
                player?.setPaused(snapshot?.paused != true)
                return
            }
            ui.updateControlsVisible(!ui.controlsVisible)
            if (ui.controlsVisible) wake()
            requestFocus()
        }

        override fun onDoubleTapAt(xFraction: Float) {
            if (pipMode) togglePip() else toggleFullscreen()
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

        override fun onTimeStartClicked() {
            markTimeStart()
            openParams()
        }

        override fun onTimeStartLongClicked() {
            clearTimeStart()
            openParams()
        }

        override fun onTimeEndClicked() {
            markTimeEnd()
            openParams()
        }

        override fun onTimeEndLongClicked() {
            clearTimeEnd()
            openParams()
        }

        override fun onTimeResetClicked() {
            resetTimeMarks()
            openParams()
        }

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

        override fun onVideoTrackClicked() = openTracks("video")

        override fun onDanmuSettingClicked() {
            openDanmuSettings()
        }

        override fun onDanmuSettingLongClicked() = onDanmuSettingClicked()

        override fun onDanmuSearchClicked() = openDanmuSearch()

        override fun onDanmuSearchLongClicked() = openDanmuSearch()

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
    var browseFailed by remember { mutableStateOf(false) }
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
                // 只有真拿到 http(s) 地址才给这个入口：play 失败时 currentUrl 常常是空串，
                // 点了 browse 会静默失败，看起来像「按钮坏了」。
                if (url.startsWith("http", ignoreCase = true)) {
                    TextButton(onClick = {
                        browseFailed = !runCatching {
                            if (!Desktop.isDesktopSupported() ||
                                !Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)
                            ) {
                                false
                            } else {
                                Desktop.getDesktop().browse(URI(url))
                                true
                            }
                        }.getOrDefault(false)
                    }) { Text("用系统浏览器播放") }
                }
                TextButton(onClick = onClose) { Text("返回") }
            }
            if (browseFailed) {
                Text(
                    "无法调用系统浏览器，请手动复制上面的地址",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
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

/** 播放器接管的按键：按下即消费（避免焦点按钮进入按下态），抬手执行，长按不连发。 */
private val PLAYER_HOT_KEYS = setOf(
    Key.Spacebar,
    Key.DirectionLeft,
    Key.DirectionRight,
    Key.DirectionUp,
    Key.DirectionDown,
    Key.Escape,
    Key.F,
    Key.P,
    Key.N,
    Key.B,
    Key.I,
    Key.M,
    Key.L,
)

/** 起播解析结果：与内核创建并行跑，[forUrl] 用来丢弃换集后迟到的旧结果。 */
private sealed interface PlayPrepare {
    val forUrl: String

    class Loading(override val forUrl: String) : PlayPrepare

    class Ready(
        override val forUrl: String,
        val result: DesktopSourceClient.PlayResult,
        val playUrl: String,
    ) : PlayPrepare

    class Failed(override val forUrl: String, val message: String) : PlayPrepare
}
/** 距离结尾多少毫秒开始预解析下一集。 */
private const val PRELOAD_WINDOW_MS = 90_000L
private const val GESTURE_DOUBLE_TAP_MS = 300L
/** 片头/片尾提示自动跳过的倒计时秒数（与手机端一致）。 */
private const val INTRO_PROMPT_COUNTDOWN = 3

private const val ASPECT_AUTO = "自动"
private const val ASPECT_FILL = "铺满"

/** 睡眠定时可选时长（分钟），顺序与手机端一致。 */
private val SLEEP_TIMER_MINUTES = listOf(15, 30, 60, 90)

/**
 * 单调时钟（毫秒），等价手机端 `SystemClock.elapsedRealtime()`。
 * 睡眠定时不能用墙钟：改系统时间 / NTP 校准会让计时提前结束或无限延后。
 */
private fun monotonicMs(): Long = System.nanoTime() / 1_000_000L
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
