package com.github.avbox.desktop.page

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp
import com.github.avbox.desktop.data.DesktopDownloadManager
import com.github.avbox.desktop.data.DesktopSourceClient
import com.github.avbox.desktop.data.DesktopSourceClient.Outcome
import com.github.avbox.osc.bean.DownloadRequest
import com.github.avbox.osc.bean.Movie
import com.github.avbox.osc.bean.SourceBean
import com.github.avbox.osc.bean.VodInfo
import com.github.avbox.osc.ui.DetailHeroPoster
import com.github.avbox.osc.ui.EpisodeSheet
import com.github.avbox.osc.ui.components.HomeBackdrop
import com.github.avbox.osc.ui.components.ImagePalette
import com.github.avbox.osc.ui.components.LoadState
import com.github.avbox.osc.ui.components.LocalTopBarGlassBackdrop
import com.github.avbox.osc.ui.components.LoadStateBox
import com.github.avbox.osc.ui.components.TopBarActionBox
import com.github.avbox.osc.ui.flatHeroLayout
import com.github.avbox.osc.ui.page.DetailContentScreen
import com.github.avbox.osc.ui.page.HeroScrollFadeDistance
import com.github.avbox.osc.ui.page.heroScrollProgress
import com.github.avbox.osc.ui.platformSupportsFlatDetailHero
import com.github.avbox.osc.ui.platform.PlatformBackHandler
import com.github.avbox.osc.ui.platform.PlatformLoadingIndicator
import com.github.avbox.osc.ui.platform.isPlatformGlassSupported
import com.github.avbox.osc.ui.platform.platformLayerBackdrop
import com.github.avbox.osc.ui.platform.rememberPlatformLayerBackdrop
import com.github.avbox.osc.ui.platform.screenHeightDp
import com.github.avbox.osc.ui.platform.screenWidthDp
import com.github.avbox.osc.ui.platform.smallestScreenWidthDp
import com.github.avbox.osc.ui.theme.AppThemeState
import com.github.avbox.osc.ui.theme.LiquidGlassState
import com.github.avbox.osc.util.TmdbImages
import com.github.avbox.ui.resources.Res
import com.github.avbox.ui.resources.common_back
import com.github.avbox.ui.resources.common_retry
import com.github.avbox.ui.resources.ic_arrow_left
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource

/**
 * 详情内容区：`DetailHero` 的 flat 分支（宽窗口/横屏）**只画文字不画海报**，
 * 背景必须由页面铺（手机端在 `DetailScreen` 里做的是同一件事）。
 * 这里补三层：全屏海报 → 页面遮罩 → 随滚动加深的遮罩，否则就是白底白字。
 */
@Composable
private fun DetailContent(
    host: DesktopDetailHost,
    info: VodInfo,
    displaySourceName: String,
    onBack: () -> Unit,
    startInset: androidx.compose.ui.unit.Dp = androidx.compose.ui.unit.Dp(0f),
) {
    val listState = rememberLazyListState()
    // 与原版一致：宽窗口走 flat 版式（全屏背幕 + 文字压底），由本页负责铺海报与遮罩。
    val flat = platformSupportsFlatDetailHero() && flatHeroLayout(
        smallestScreenWidthDp(),
        screenWidthDp(),
        screenHeightDp(),
    )
    val fadePx = with(LocalDensity.current) { HeroScrollFadeDistance.roundToPx() }
    val heroProgress by remember(listState, fadePx) {
        derivedStateOf {
            heroScrollProgress(
                listState.firstVisibleItemIndex,
                listState.firstVisibleItemScrollOffset,
                fadePx,
            )
        }
    }
    // 原版：flat 详情强制深色配色，并用跟随主题种子的动态色，保证白字与按钮可读。
    val darkTheme = isSystemInDarkTheme() || flat
    // 与手机端 `DetailScreen` 同口径：详情页配色优先取**封面主色**（首页 Hero 已算过的直接命中缓存），
    // 海报加载完成后用真实像素再校准一次；两者都没有才退回主题种子色。
    val seedScope = rememberCoroutineScope()
    var backdropSeed by remember(info.pic) { mutableStateOf<Int?>(null) }
    val cachedSeed = remember(info.pic) { HomeBackdrop.seedOf(info.pic) }
    val schemeSeed = backdropSeed ?: cachedSeed ?: if (flat) AppThemeState.config.seedArgb else null
    val scheme = if (schemeSeed != null) {
        AppThemeState.customScheme(
            schemeSeed,
            darkTheme,
            AppThemeState.config.style,
        )
    } else {
        MaterialTheme.colorScheme
    }
    // 详情页卡片的玻璃雾面要采样页面背幕；宽窗口的 flat 版式才有整屏海报可采。
    // 窄窗口背景是纯色，采不到东西，保持原来的半透明卡即可。
    val pageBackdrop = rememberPlatformLayerBackdrop(onDraw = { drawContent() })
    val glassEnabled = flat &&
        LiquidGlassState.config.controlsEnabled &&
        isPlatformGlassSupported()
    MaterialTheme(colorScheme = scheme) {
        Box(modifier = Modifier.fillMaxSize()) {
            if (flat) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(
                            if (glassEnabled) {
                                Modifier.platformLayerBackdrop(pageBackdrop)
                            } else {
                                Modifier
                            },
                        ),
                ) {
                    if (!info.pic.isNullOrBlank() || TmdbImages.isActive()) {
                        DetailHeroPoster(
                            vm = host,
                            title = info.name ?: "TVBox",
                            altTitle = info.en,
                            picture = info.pic,
                            year = info.year,
                            onImage = { image ->
                                seedScope.launch {
                                    val seed = withContext(Dispatchers.Default) { ImagePalette.seedOf(image) }
                                    if (seed != null && backdropSeed == null) {
                                        backdropSeed = seed
                                        com.github.avbox.osc.util.AppLog.i(
                                            "desktop detail seed: " + Integer.toHexString(seed)
                                        )
                                    }
                                }
                            },
                            onBackdropPic = {},
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        // 没有海报（源不提供 + TMDB 未启用）时给深色底，保证 flat Hero 的白字可读
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Brush.verticalGradient(listOf(Color(0xFF15151A), Color(0xFF2C2C33)))),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Brush.verticalGradient(*FlatPageScrimStops)),
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.45f * heroProgress)),
                    )
                }
            }
            // 原版详情页在内容之下垫 36dp 深色渐变，自绘标题栏的按钮才不会被海报吞掉。
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .height(36.dp)
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Black.copy(alpha = 0.22f), Color.Transparent),
                        ),
                    ),
            )
            Box(modifier = Modifier.fillMaxSize().padding(start = startInset)) {
                CompositionLocalProvider(
                    LocalTopBarGlassBackdrop provides if (glassEnabled) pageBackdrop else null,
                ) {
                    DetailContentScreen(
                        host = host,
                        info = info,
                        displaySourceName = displaySourceName,
                        listState = listState,
                        onPosterPic = {},
                        onSeed = { seed -> if (seed != null && backdropSeed == null) backdropSeed = seed },
                        onBack = onBack,
                        onSearch = { keyword ->
                            com.github.avbox.osc.ui.platform.PlatformToast.show(
                                "请到首页顶栏搜索「" + keyword + "」",
                            )
                        },
                        onMusic = { host.playMusic() },
                        onCast = {},
                        // 桌面端无 DLNA 投屏能力，隐藏空实现的投屏按钮
                        showCast = false,
                        // 侧边导航占宽时内容整体右移，导航胶囊才不会盖住标题/播放按钮
                        bottomContentPadding = 32.dp,
                    )
                }
            }
        }
    }
}

/** flat 版式的整页遮罩（与手机端 `DetailScreen` 同一组渐隐停靠点）。 */
private val FlatPageScrimStops = arrayOf(
    0f to Color.Black.copy(alpha = 0.05f),
    0.45f to Color.Black.copy(alpha = 0.28f),
    0.75f to Color.Black.copy(alpha = 0.48f),
    1f to Color.Black.copy(alpha = 0.62f),
)

/**
 * 桌面端详情页：与手机端共用 `:ui` 的 DetailContentScreen（Hero/剧集/线路/TMDB 区块同一份代码）。
 * 数据层走 DesktopSourceClient（type=1/4 纯 HTTP），状态容器是 [DesktopDetailHost]。
 *
 * 注意 flat 版式（宽窗口）必须自己铺全屏海报 + 遮罩：`DetailHero` 的 flat 分支只画文字，
 * 背景海报由页面负责（手机端在 DetailScreen 里做同一件事），漏掉就是白底白字全白页。
 */
@Composable
fun DesktopDetailPage(
    client: DesktopSourceClient,
    source: SourceBean,
    videoId: String,
    fallbackTitle: String,
    fallbackPic: String? = null,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    onBack: () -> Unit,
    onPlay: (
        url: String,
        label: String,
        episodes: List<Pair<String, String>>,
        index: Int,
        playFlag: String?,
        vodInfo: VodInfo?,
        music: Boolean,
    ) -> Unit =
        { _, _, _, _, _, _, _ -> },
) {
    val scope = rememberCoroutineScope()
    val host = remember(source.key, videoId) { DesktopDetailHost(source, videoId, scope) }
    // 列表页点进来的那条记录：详情接口不带 name/pic 时用它补齐
    val seed = remember(source.key, videoId, fallbackTitle, fallbackPic) {
        Movie.Video().apply {
            id = videoId
            name = fallbackTitle
            pic = fallbackPic
        }
    }
    var loading by remember(source.key, videoId) { mutableStateOf(true) }
    var error by remember(source.key, videoId) { mutableStateOf<String?>(null) }
    var reloadTick by remember(source.key, videoId) { mutableStateOf(0) }
    // 图片类内容（漫画）：详情页内置阅读器，不打开视频播放器
    var pictureRequest by remember(source.key, videoId) { mutableStateOf<PictureRequest?>(null) }
    var pictureImages by remember { mutableStateOf<List<String>>(emptyList()) }
    var pictureHeaders by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var pictureLoading by remember { mutableStateOf(false) }
    var pictureError by remember { mutableStateOf<String?>(null) }

    // Esc / Backspace：阅读器打开时先关闭阅读器，否则返回列表
    PlatformBackHandler(enabled = true) {
        if (pictureRequest != null) pictureRequest = null else onBack()
    }

    LaunchedEffect(source.key, videoId, reloadTick) {
        loading = true
        error = null
        com.github.avbox.osc.util.AppLog.i("desktop detail open: " + source.key + " id=" + videoId)
        when (val outcome = client.detail(source, videoId)) {
            is Outcome.Ok -> {
                // 双保险：detail 若因取消未及时中断仍返回了结果，只要当前详情页已切走
                // （协程取消或 videoId 变化），就丢弃这份过期数据，避免串片。
                if (!currentCoroutineContext().isActive) return@LaunchedEffect
                val ok = host.submitVideo(outcome.value, seed)
                com.github.avbox.osc.util.AppLog.i(
                    "desktop detail ok: " + source.key + " id=" + videoId + " submitted=" + ok
                )
                if (!ok) error = "该条目没有可播放线路"
            }
            is Outcome.Err -> {
                com.github.avbox.osc.util.AppLog.e("desktop detail err: " + source.key + " " + outcome.message)
                error = outcome.message
            }
        }
        loading = false
    }

    // 图片章节：按当前话重新请求 pics:// 列表
    LaunchedEffect(pictureRequest) {
        val request = pictureRequest ?: return@LaunchedEffect
        pictureLoading = true
        pictureError = null
        pictureImages = emptyList()
        val chapterUrl = request.chapters.getOrNull(request.index)?.second.orEmpty()
        when (val outcome = client.pictures(source, chapterUrl, request.playFlag)) {
            is Outcome.Ok -> {
                pictureImages = outcome.value.images
                pictureHeaders = outcome.value.headers
            }

            is Outcome.Err -> pictureError = outcome.message
        }
        pictureLoading = false
    }

    LaunchedEffect(host) {
        host.onPictureEpisode = { _, _, episodes, index, playing ->
            pictureRequest = PictureRequest(
                title = fallbackTitle,
                chapters = episodes.map { (it.name ?: "") to (it.url ?: "") },
                index = index,
                playFlag = playing.playFlag,
            )
        }
        host.onPlayEpisode = { url, label, episodes, index, playing, music ->
            onPlay(
                url,
                fallbackTitle + "·" + label,
                episodes.map { (it.name ?: "") to (it.url ?: "") },
                index,
                playing.playFlag,
                playing,
                music,
            )
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        when {
            loading -> Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                PlatformLoadingIndicator(Modifier.size(64.dp))
            }

            error != null -> LoadStateBox(
                state = LoadState.Error(error),
                emptyText = "",
                errorText = error ?: "",
                retryText = stringResource(Res.string.common_retry),
                onRetry = { reloadTick++ },
                modifier = Modifier.fillMaxSize(),
            )

            else -> {
                val snapshot by host.vodUi.collectAsState()
                val info = snapshot?.info
                LaunchedEffect(info) {
                    com.github.avbox.osc.util.AppLog.i(
                        "desktop detail ui: info=" + (info != null) +
                            " name=" + info?.name + " pic=" + info?.pic?.take(40) +
                            " flags=" + info?.seriesFlags?.size + " map=" + info?.seriesMap?.size +
                            " flag=" + info?.playFlag
                    )
                }
                if (info != null) {
                    DetailContent(
                        host = host,
                        info = info,
                        displaySourceName = source.name ?: source.key.orEmpty(),
                        onBack = onBack,
                        startInset = contentPadding.calculateStartPadding(LocalLayoutDirection.current),
                    )
                    // 手机端在 DetailScreen 里渲染选集弹层；桌面端同样复用共享 EpisodeSheet
                    EpisodeSheet(
                        vm = host,
                        slideFromEnd = false,
                        showQuality = false,
                        onDownloadSelected = { indices ->
                            host.exitEpisodeSelect()
                            host.dismissEpisodeSheet()
                            scope.launch {
                                enqueueEpisodeDownloads(
                                    client = client,
                                    source = source,
                                    info = info,
                                    videoId = videoId,
                                    fallbackTitle = fallbackTitle,
                                    indices = indices,
                                )
                            }
                        },
                    )
                } else {
                    // 兜底：既不在 loading 也没 error 但没内容（异常路径），给出可见提示而不是全白
                    com.github.avbox.osc.util.AppLog.e("desktop detail blank: " + source.key + " id=" + videoId)
                    LoadStateBox(
                        state = LoadState.Empty,
                        emptyText = "详情内容为空（" + (source.name ?: source.key.orEmpty()) + "）",
                        errorText = "",
                        retryText = "",
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
        // 加载/报错时也给一个明确的返回入口（顶栏只有详情内容渲染后才有）
        if (loading || error != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(
                        start = contentPadding.calculateStartPadding(LocalLayoutDirection.current) + 16.dp,
                        top = 16.dp,
                    ),
            ) {
                TopBarActionBox(
                    iconRes = Res.drawable.ic_arrow_left,
                    contentDescription = stringResource(Res.string.common_back),
                    onClick = onBack,
                )
            }
        }

        // 图片阅读器：整页覆盖在详情之上，关闭后回到详情
        pictureRequest?.let { request ->
            DesktopPictureReader(
                title = request.title,
                chapterName = request.chapters.getOrNull(request.index)?.first.orEmpty(),
                chapterIndex = request.index,
                chapterCount = request.chapters.size,
                images = pictureImages,
                headers = pictureHeaders,
                loading = pictureLoading,
                error = pictureError,
                onClose = { pictureRequest = null },
                onPrevChapter = {
                    if (request.index > 0) pictureRequest = request.copy(index = request.index - 1)
                },
                onNextChapter = {
                    if (request.index < request.chapters.lastIndex) {
                        pictureRequest = request.copy(index = request.index + 1)
                    }
                },
            )
        }
    }
}

/** 图片阅读请求：整部作品的章节列表 + 当前话。 */
private data class PictureRequest(
    val title: String,
    val chapters: List<Pair<String, String>>,
    val index: Int,
    val playFlag: String?,
)

/** 批量下载：逐集解析直链后交给桌面下载引擎（HLS/直链由引擎自动判断）。 */
private suspend fun enqueueEpisodeDownloads(
    client: DesktopSourceClient,
    source: SourceBean,
    info: VodInfo,
    videoId: String,
    fallbackTitle: String,
    indices: List<Int>,
) {
    val list = info.seriesMap?.get(info.playFlag).orEmpty()
    var queued = 0
    var failed = 0
    for (index in indices.sorted()) {
        val episode = list.getOrNull(index) ?: continue
        val rawUrl = episode.url?.takeIf { it.isNotBlank() } ?: continue
        when (val outcome = client.play(source, rawUrl, info.playFlag)) {
            is Outcome.Ok -> {
                val resolved = outcome.value
                val id = DesktopDownloadManager.enqueue(
                    DownloadRequest(
                        url = resolved.url,
                        headers = resolved.headers,
                        kindHint = null,
                        title = info.name ?: fallbackTitle,
                        fileName = null,
                        sourceKey = source.key.orEmpty(),
                        vodId = info.id ?: videoId,
                        vodName = info.name ?: fallbackTitle,
                        playFlag = info.playFlag,
                        episodeIndex = index,
                        episodeName = episode.name,
                        rawSeriesUrl = rawUrl,
                    ),
                )
                if (id != null) queued++ else failed++
            }

            is Outcome.Err -> failed++
        }
    }
    val message = buildString {
        append("已加入下载 ").append(queued).append(" 集")
        if (failed > 0) append("，失败 ").append(failed).append(" 集")
    }
    com.github.avbox.osc.ui.platform.PlatformToast.show(message)
}
