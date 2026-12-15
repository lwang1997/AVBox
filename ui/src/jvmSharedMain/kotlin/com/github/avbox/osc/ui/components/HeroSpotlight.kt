package com.github.avbox.osc.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.bean.Movie
import com.github.avbox.osc.bean.TMDB_SOURCE_KEY
import com.github.avbox.osc.util.AppLog
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.github.avbox.osc.ui.platform.horizontalDragPager
import com.github.avbox.osc.ui.platform.screenHeightDp
import com.github.avbox.ui.resources.*
import org.jetbrains.compose.resources.stringResource

private const val HERO_SPOTLIGHT_PAGES_PER_SET = 100_000

private const val HERO_SPOTLIGHT_HEIGHT_RATIO = 0.58f

val HeroSpotlightFadeStops = arrayOf(
    0.45f to 0f,
    0.55f to 0.22f,
    0.65f to 0.47f,
    0.75f to 0.70f,
    0.85f to 0.90f,
    0.93f to 0.975f,
    1f to 1f,
)

private val HeroSpotlightMinHeight = 360.dp

private val HeroSpotlightMaxHeight = 560.dp

fun heroSpotlightHeight(screenHeightDp: Int): Dp =
    (screenHeightDp * HERO_SPOTLIGHT_HEIGHT_RATIO).dp
        .coerceIn(HeroSpotlightMinHeight, HeroSpotlightMaxHeight)

@Composable
fun HeroSpotlight(
    videos: List<Movie.Video>,
    backdropColor: Color,
    onBackdropSeed: (Int?) -> Unit,
    onPosterPic: (String) -> Unit,
    onCardClick: (Movie.Video) -> Unit,
    modifier: Modifier = Modifier,
    fadeToBackdrop: Boolean = false,
    /** 与 [videos] 下标对齐的 TMDB 海报 path：源站缩略图太糊时换成高清图，空串表示没命中。 */
    tmdbPaths: List<String> = emptyList(),
) {
    if (videos.isEmpty()) return
    val count = videos.size
    val pagerState = rememberPagerState(
        initialPage = count * (HERO_SPOTLIGHT_PAGES_PER_SET / 2),
        pageCount = { count * HERO_SPOTLIGHT_PAGES_PER_SET },
    )
    val heroHeight = heroSpotlightHeight(screenHeightDp())
    val current = videos[pagerState.currentPage % count]
    val scope = rememberCoroutineScope()
    var settledPage by remember { mutableStateOf(pagerState.settledPage) }
    // 主色就绪的版本号：小图探针 / 大图解码算完主色后自增，驱动下面的 LaunchedEffect 重新判断
    var seedVersion by remember { mutableIntStateOf(0) }

    LaunchedEffect(pagerState, videos) {
        snapshotFlow { pagerState.settledPage }.collect { settledPage = it }
    }

    val settledVideo = videos[settledPage % count]
    val settledPic = settledVideo.pic
    val heroSize = rememberHeroImageSizes().poster
    val settledTmdbPath = if (settledVideo.sourceKey == TMDB_SOURCE_KEY) {
        null
    } else {
        tmdbPaths.getOrNull(settledPage % count)?.takeIf { it.isNotEmpty() }
            ?: LocalTmdbPosterLookup.current(settledVideo.name, settledVideo.year, settledVideo.en)
    }
    val settledUrl = settledTmdbPath
        ?.takeIf { it.isNotEmpty() }
        ?.let { tmdbUrlOf(it, heroSize) }
        ?: settledPic

    // 背幕固定用源站图：它多半已经因为列表显示而过一次 Coil 缓存，40dp 模糊下与高清图没区别；
    // 换成 TMDB 高清地址反而要重新下载，图没到的那一两秒背幕会先退回纯色，看着像闪一下。
    val backdropPicOf = settledPic?.takeIf { it.isNotEmpty() } ?: settledUrl.orEmpty()

    LaunchedEffect(settledPage, settledUrl, seedVersion) {
        val known = HomeBackdrop.has(settledPic)
        AppLog.i("echo-home-backdrop settle page=$settledPage known=$known hero=$heroSize pic=${settledPic.orEmpty().takeLast(24)}")
        if (!known) {
            // 主色由 HeroSeedProbe 用站点封面提前算好，没到就先不动背景
            return@LaunchedEffect
        }
        AppLog.i("echo-home-backdrop apply pic=${backdropPicOf.takeLast(24)} seed=${HomeBackdrop.seedOf(settledPic) ?: -1}")
        onPosterPic(backdropPicOf)
        onBackdropSeed(HomeBackdrop.seedOf(settledPic))
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(heroHeight),
    ) {
        HorizontalPager(
            state = pagerState,
            modifier = Modifier
                .fillMaxSize()
                .horizontalDragPager(pagerState),
            // 只预载相邻一页：hero 用的是原图，一次拉 5 张会互相抢带宽，反而让当前这张更慢；
            // 主色改由 w342 小图提前算（见 HeroSeedProbe），不靠大图预载
            beyondViewportPageCount = 1,
        ) { page ->
            val video = videos[page % count]
            val pagePath = if (video.sourceKey == TMDB_SOURCE_KEY) {
                null
            } else {
                tmdbPaths.getOrNull(page % count)?.takeIf { it.isNotEmpty() }
                    ?: LocalTmdbPosterLookup.current(video.name, video.year, video.en)
                        ?.takeIf { it.isNotEmpty() }
            }
            // 用 w342 小图提前算主色：几十 KB，比等 hero 那张原图快一个量级
            HeroSeedProbe(pic = video.pic) { seedVersion++ }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (fadeToBackdrop) {
                            Modifier
                                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                                .drawWithContent {
                                    drawContent()
                                    drawRect(
                                        brush = Brush.verticalGradient(
                                            *HeroSpotlightFadeStops
                                                .map { (position, alpha) ->
                                                    position to Color.White.copy(alpha = 1f - alpha)
                                                }
                                                .toTypedArray(),
                                        ),
                                        blendMode = BlendMode.DstIn,
                                    )
                                }
                        } else {
                            Modifier
                        },
                    )
                    .clickable { onCardClick(video) },
            ) {
                VodPoster(
                    name = video.name,
                    pic = video.pic,
                    modifier = Modifier.fillMaxSize(),
                    size = heroSize,
                    year = video.year,
                    sourceKey = video.sourceKey,
                    tmdbCacheOnly = true,
                    altName = video.en,
                    tmdbPath = pagePath,
                    onImage = { image ->
                        val pic = video.pic
                        if (!HomeBackdrop.has(pic)) {
                            scope.launch {
                                val seed = withContext(Dispatchers.Default) { ImagePalette.seedOf(image) }
                                HomeBackdrop.put(pic, seed)
                                AppLog.i("echo-home-backdrop seed=${seed ?: -1} pic=${pic.orEmpty().takeLast(24)}")
                                seedVersion++
                            }
                        }
                    },
                )
                if (!fadeToBackdrop) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    *HeroSpotlightFadeStops
                                        .map { (position, alpha) ->
                                            position to backdropColor.copy(alpha = alpha)
                                        }
                                        .toTypedArray(),
                                ),
                            ),
                    )
                }
            }
        }
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(bottom = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            HeroSpotlightCaption(video = current)
            if (count > 1) {
                HeroSpotlightDots(
                    count = count,
                    selected = pagerState.currentPage % count,
                )
            }
        }
    }
}

@Composable
private fun HeroSpotlightCaption(video: Movie.Video) {
    Text(
        text = video.name ?: "",
        style = MaterialTheme.typography.headlineSmall,
        fontWeight = FontWeight(800),
        color = MaterialTheme.colorScheme.onSurface,
        textAlign = TextAlign.Center,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 24.dp, end = 24.dp),
    )
    val rating = ratingBadgeText(video.note)
    if (!rating.isNullOrBlank()) {
        Text(
            text = if (rating != video.note?.trim()) stringResource(Res.string.detail_rating, rating) else rating,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
            maxLines = 1,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp, start = 24.dp, end = 24.dp),
        )
    }
}

@Composable
private fun HeroSpotlightDots(count: Int, selected: Int) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 12.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(count) { index ->
            val active = index == selected
            Box(
                modifier = Modifier
                    .padding(horizontal = 3.dp)
                    .size(width = if (active) 18.dp else 6.dp, height = 6.dp)
                    .clip(RoundedCornerShape(50))
                    .background(
                        if (active) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.24f)
                        },
                    ),
            )
        }
    }
}

/**
 * 直接用站点封面算主色：这张图本来就作为底图在显示（同一 URL，Coil 只会下载一次），
 * 不用额外下载 TMDB 小图，主色也能和第一眼看到的图对上。
 */
@Composable
private fun HeroSeedProbe(pic: String?, onSeed: () -> Unit) {
    if (pic.isNullOrEmpty() || HomeBackdrop.has(pic)) return
    var done by remember(pic) { mutableStateOf(false) }
    if (done) return
    val context = LocalPlatformContext.current
    val request = remember(context, pic) {
        ImageRequest.Builder(context)
            .data(pic)
            .build()
    }
    AsyncImage(
        model = request,
        contentDescription = null,
        onState = { state ->
            if (!done && state is AsyncImagePainter.State.Success) {
                done = true
                HomeBackdrop.put(pic, ImagePalette.seedOf(state.result.image))
                onSeed()
            }
        },
        modifier = Modifier.size(1.dp),
    )
}
