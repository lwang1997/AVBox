package com.github.avbox.osc.ui.components

import androidx.compose.runtime.Composable
import com.github.avbox.osc.bean.TmdbPosterCache

/** 有缓存源时提供 TMDB 海报查找；没有就直通（桌面端第一版可能还没接）。 */
@Composable
fun WithTmdbPosterLookup(cache: TmdbPosterCache?, content: @Composable () -> Unit) {
    if (cache == null) content() else ProvideTmdbPosterLookup(cache, content)
}
