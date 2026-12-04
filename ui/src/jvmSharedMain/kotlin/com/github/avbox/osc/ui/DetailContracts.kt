package com.github.avbox.osc.ui

import com.github.avbox.osc.bean.TmdbDetail
import com.github.avbox.osc.bean.TmdbEpisode
import kotlinx.coroutines.flow.StateFlow

/**
 * 详情页共享 Composable（选集/TMDB 区块）对平台侧 VM 的最小契约。
 * `DetailViewModel` 实现这两个接口；桌面端可由独立状态容器实现。
 */
interface DetailEpisodesHost {
    val vodUi: StateFlow<VodUiSnapshot?>
    val tmdbEpisodeMeta: StateFlow<List<TmdbEpisode>?>
    val episodeSheet: StateFlow<Boolean>
    val episodeSelectMode: StateFlow<Boolean>
    val selectedEpisodes: StateFlow<Set<Int>>
    val episodeListWide: StateFlow<Boolean>
    val qualityOptions: StateFlow<List<String>>
    val qualitySelected: StateFlow<Int>

    fun seasonHintFor(name: String?, flag: String?): Int?

    fun ensureTmdbEpisodeMeta(
        name: String?,
        altName: String?,
        year: Int,
        episodeCount: Int,
        seasonHint: Int?,
        sourceOrder: List<Int>,
    )

    fun onEpisodeClick(position: Int)
    fun showEpisodeSheet()
    fun dismissEpisodeSheet()
    fun startEpisodeSelect(index: Int)
    fun toggleEpisodeSelect(index: Int)
    fun selectAllEpisodes()
    fun exitEpisodeSelect()
    fun switchQuality(position: Int)
    fun toggleReverse()
    fun toggleEpisodeListStyle()
}

interface DetailTmdbHost {
    val tmdbDetail: StateFlow<TmdbDetail?>
    val tmdbPerson: StateFlow<TmdbPersonState?>

    // DetailHero 需要的 TMDB 海报/高清图状态与方法
    val tmdbLogoPath: StateFlow<String?>
    val tmdbHeroImages: StateFlow<TmdbImagesState?>
    val tmdbHeroBackdrops: StateFlow<TmdbImagesState?>
    val tmdbPosterPath: StateFlow<TmdbPosterPathState?>
    val tmdbPosterStyleCode: StateFlow<Int>

    fun ensureTmdbDetail(name: String?, altName: String?, year: Int)
    fun ensureTmdbPerson(id: Int)
    fun ensureTmdbLogo(title: String?, altTitle: String?, year: Int)
    fun clearTmdbLogo()
    fun ensureTmdbHeroImages(title: String?, altTitle: String?, year: Int)
    fun ensureTmdbHeroBackdrops(title: String?, altTitle: String?, year: Int)
    fun ensureTmdbPosterPath(title: String?, altTitle: String?, year: Int)
}
