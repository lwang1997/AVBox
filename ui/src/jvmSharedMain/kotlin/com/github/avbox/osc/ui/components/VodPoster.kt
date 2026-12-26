package com.github.avbox.osc.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import coil3.Image
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import com.github.avbox.osc.bean.TMDB_SOURCE_KEY
import com.github.avbox.osc.bean.TmdbPosterCache
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.VodPicUrls
import com.github.avbox.osc.util.TmdbImages
import com.github.avbox.osc.util.TmdbImageQuality
import com.github.avbox.osc.ui.platform.platformCrossfade
import com.github.avbox.osc.ui.platform.platformTextStyleNoFontPadding
import com.github.avbox.osc.ui.platform.screenWidthDp

private const val UnnamedPosterKey = "！"

val LocalTmdbPosterLookup = staticCompositionLocalOf<(String?, Int, String?) -> String?> {
    { _, _, _ -> null }
}

@Composable
fun ProvideTmdbPosterLookup(cache: TmdbPosterCache, content: @Composable () -> Unit) {
    val lookup = remember(cache) {
        { name: String?, year: Int, altName: String? -> cache.tmdbCachedPoster(name, year, altName) }
    }
    CompositionLocalProvider(LocalTmdbPosterLookup provides lookup, content = content)
}

enum class PosterSize { THUMB, LARGE, WIDE, FULL }

const val HERO_IMAGE_LARGE_MAX_WIDTH_PX = 800

data class HeroImageSizes(val poster: PosterSize, val backdrop: PosterSize)

fun heroPosterSize(widthPx: Int): PosterSize =
    if (widthPx <= HERO_IMAGE_LARGE_MAX_WIDTH_PX) PosterSize.LARGE else PosterSize.FULL

fun heroBackdropSize(widthPx: Int): PosterSize = when {
    widthPx <= HERO_IMAGE_LARGE_MAX_WIDTH_PX -> PosterSize.LARGE
    else -> PosterSize.WIDE
}

@Composable
fun rememberHeroImageSizes(): HeroImageSizes {
    val density = LocalDensity.current
    val widthPx = with(density) { screenWidthDp().dp.roundToPx() }
    return remember(widthPx) {
        HeroImageSizes(heroPosterSize(widthPx), heroBackdropSize(widthPx))
    }
}

private const val POSTER_CHAR_WIDTH_RATIO = 0.46f

private val PosterPalette = intArrayOf(
    0xFFEF5350.toInt(),
    0xFFEC407A.toInt(),
    0xFFAB47BC.toInt(),
    0xFF7E57C2.toInt(),
    0xFF5C6BC0.toInt(),
    0xFF42A5F5.toInt(),
    0xFF29B6F6.toInt(),
    0xFF26C6DA.toInt(),
    0xFF26A69A.toInt(),
    0xFF66BB6A.toInt(),
    0xFF9CCC65.toInt(),
    0xFFD4E157.toInt(),
    0xFFFFEE58.toInt(),
    0xFFFFCA28.toInt(),
    0xFFFFA726.toInt(),
    0xFFFF7043.toInt(),
    0xFF8D6E63.toInt(),
    0xFFBDBDBD.toInt(),
    0xFF78909C.toInt(),
)

fun posterSeedColor(name: String?): Int {
    val key = posterFirstChar(name)
    return PosterPalette[(key.hashCode() and Int.MAX_VALUE) % PosterPalette.size]
}

fun posterFirstChar(name: String?): String {
    val text = name?.trim().orEmpty()
    if (text.isEmpty()) return UnnamedPosterKey
    return text.take(if (text[0].isHighSurrogate()) 2 else 1)
}

@Composable
fun VodPoster(
    name: String?,
    pic: String?,
    modifier: Modifier = Modifier,
    size: PosterSize = PosterSize.THUMB,
    year: Int = 0,
    sourceKey: String? = null,
    resolveTmdb: Boolean = true,
    tmdbCacheOnly: Boolean = false,
    altName: String? = null,
    tmdbPath: String? = null,
    /** 显式主图地址（如已拼好的 TMDB 图片 URL）：加载期间/失败时仍回退到站点封面 [pic]。 */
    primaryUrl: String? = null,
    onImage: ((Image) -> Unit)? = null,
    /** 当前请求地址真正加载成功时回调（用于轮播确认下一张可用）。 */
    onUrlShown: ((String) -> Unit)? = null,
) {
    val preferLarge = size != PosterSize.THUMB
    val tmdbUrl = if (resolveTmdb && !name.isNullOrBlank() && sourceKey != TMDB_SOURCE_KEY) {
        val path = tmdbPath ?: if (tmdbCacheOnly) LocalTmdbPosterLookup.current(name, year, altName) else null
        path?.takeIf { it.isNotEmpty() }?.let { tmdbUrlOf(it, size) }
    } else {
        null
    }
    val siteUrl = if (preferLarge) VodPicUrls.largePosterUrl(pic) else pic
    var showFallback by remember(pic, tmdbUrl, primaryUrl) { mutableStateOf(false) }
    var posterUrl by remember(pic, siteUrl, tmdbUrl, primaryUrl) {
        mutableStateOf(primaryUrl ?: tmdbUrl ?: siteUrl)
    }
    var imageLoaded by remember(posterUrl) { mutableStateOf(false) }
    val context = LocalPlatformContext.current
    val request = remember(context, posterUrl, preferLarge) {
        ImageRequest.Builder(context)
            .data(posterUrl)
            .apply {
                platformCrossfade(preferLarge)
            }
            .build()
    }
    val baseRequest = remember(context, pic) {
        ImageRequest.Builder(context)
            .data(pic)
            .platformCrossfade(false)
            .build()
    }
    val baseUnderlay = preferLarge && !pic.isNullOrEmpty() &&
        posterUrl != pic && !showFallback && !imageLoaded

    Box(modifier = modifier) {
        if (showFallback) PosterFallback(name)
        if (baseUnderlay) {
            AsyncImage(
                model = baseRequest,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        AsyncImage(
            model = request,
            contentDescription = name,
            contentScale = ContentScale.Crop,
            onState = { state ->
                if (state is AsyncImagePainter.State.Error) {
                    val fallback = when {
                        primaryUrl != null && posterUrl == primaryUrl -> siteUrl
                        tmdbUrl != null && posterUrl == tmdbUrl -> siteUrl
                        posterUrl != pic -> pic
                        else -> null
                    }
                    AppLog.i(
                        "VodPoster error url=${posterUrl.orEmpty().takeLast(64)} " +
                            "fallback=${fallback?.takeLast(48) ?: "none"} name=${name.orEmpty().take(16)} " +
                            "msg=${state.result.throwable?.message.orEmpty().take(80)}",
                    )
                    if (fallback != null && fallback != posterUrl) posterUrl = fallback else showFallback = true
                } else {
                    showFallback = false
                    if (state is AsyncImagePainter.State.Success) {
                        imageLoaded = true
                        // 成功也记一条：验证封面链路（TMDB 图到底出来没有）时不再有盲区。
                        AppLog.i(
                            "VodPoster ok url=${posterUrl.orEmpty().takeLast(64)} name=${name.orEmpty().take(16)}",
                        )
                        onUrlShown?.invoke(posterUrl.orEmpty())
                        onImage?.invoke(state.result.image)
                    }
                }
            },
            modifier = Modifier.fillMaxSize(),
        )
    }
}

fun tmdbUrlOf(posterPath: String, size: PosterSize): String = when (size) {
    PosterSize.THUMB -> TmdbImages.imageUrl(posterPath, false)
    PosterSize.LARGE -> TmdbImages.imageUrl(posterPath, true)
    PosterSize.WIDE -> TmdbImages.backdropUrl(posterPath)
    // FULL 只给 hero 那种整屏大海报用：w780 铺满 1080p 屏幕要放大约 1.4 倍，看着发糊，
    // 所以除省流模式外直接取原图（原图一般 1000~2000px 宽，裁切后仍然清晰）
    PosterSize.FULL -> if (TmdbImages.imageQuality() == TmdbImageQuality.DataSaver) {
        TmdbImages.imageUrl(posterPath, large = true)
    } else {
        TmdbImages.fullPosterUrl(posterPath)
    }
}

@Composable
private fun PosterFallback(name: String?) {
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(posterSeedColor(name))),
        contentAlignment = Alignment.Center,
    ) {
        val charHeight = minOf(maxWidth, maxHeight) * POSTER_CHAR_WIDTH_RATIO
        val charSize = with(LocalDensity.current) { charHeight.toSp() }
        Text(
            text = posterFirstChar(name),
            style = TextStyle(
                color = Color.White,
                fontSize = charSize,
                lineHeight = charSize,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
                platformStyle = platformTextStyleNoFontPadding(),
            ),
            maxLines = 1,
            modifier = Modifier.padding(2.dp),
        )
    }
}
