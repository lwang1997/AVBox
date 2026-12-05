package com.github.avbox.desktop.page

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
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
import com.github.avbox.desktop.data.DesktopSourceClient
import com.github.avbox.desktop.data.DesktopSourceClient.Outcome
import com.github.avbox.osc.bean.Movie
import com.github.avbox.osc.bean.SourceBean
import com.github.avbox.osc.bean.VodInfo
import com.github.avbox.osc.ui.DetailHeroPoster
import com.github.avbox.osc.ui.components.LoadState
import com.github.avbox.osc.ui.components.LoadStateBox
import com.github.avbox.osc.ui.flatHeroLayout
import com.github.avbox.osc.ui.page.DetailContentScreen
import com.github.avbox.osc.ui.page.HeroScrollFadeDistance
import com.github.avbox.osc.ui.page.heroScrollProgress
import com.github.avbox.osc.ui.platformSupportsFlatDetailHero
import com.github.avbox.osc.ui.platform.PlatformLoadingIndicator
import com.github.avbox.osc.ui.platform.screenHeightDp
import com.github.avbox.osc.ui.platform.screenWidthDp
import com.github.avbox.osc.ui.platform.smallestScreenWidthDp
import com.github.avbox.osc.util.TmdbImages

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
    // 桌面恒为 false（platformSupportsFlatDetailHero=false）：DetailHero 会走常规竖排版式，
    // 自己画海报块。这里保留 flat 分支只为与共享层判定保持一致。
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
    Box(modifier = Modifier.fillMaxSize()) {
        if (flat) {
            Box(modifier = Modifier.fillMaxSize()) {
                if (!info.pic.isNullOrBlank() || TmdbImages.isActive()) {
                    DetailHeroPoster(
                        vm = host,
                        title = info.name ?: "TVBox",
                        altTitle = info.en,
                        picture = info.pic,
                        year = info.year,
                        onImage = {},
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
        Box(modifier = Modifier.fillMaxSize().padding(start = startInset)) {
            DetailContentScreen(
                host = host,
                info = info,
                displaySourceName = displaySourceName,
                listState = listState,
                onPosterPic = {},
                onSeed = {},
                onBack = onBack,
                onSearch = { /* 桌面搜索入口在浏览页顶栏，详情页暂不跳转 */ },
                onMusic = {},
                onCast = {},
                // 侧边导航占宽时内容整体右移，导航胶囊才不会盖住标题/播放按钮
                bottomContentPadding = 32.dp,
            )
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
    onPlay: (url: String, label: String, episodes: List<Pair<String, String>>, index: Int, playFlag: String?) -> Unit = { _, _, _, _, _ -> },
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

    LaunchedEffect(source.key, videoId) {
        loading = true
        error = null
        com.github.avbox.osc.util.AppLog.i("desktop detail open: " + source.key + " id=" + videoId)
        when (val outcome = client.detail(source, videoId)) {
            is Outcome.Ok -> {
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

    LaunchedEffect(host) {
        host.onPlayEpisode = { url, label, episodes, index ->
            onPlay(
                url,
                fallbackTitle + "·" + label,
                episodes.map { (it.name ?: "") to (it.url ?: "") },
                index,
                host.info?.playFlag,
            )
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        when {
            loading -> Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                PlatformLoadingIndicator(Modifier.size(64.dp))
            }

            error != null -> LoadStateBox(
                state = LoadState.Empty,
                emptyText = error ?: "",
                errorText = "",
                retryText = "",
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
    }
}
