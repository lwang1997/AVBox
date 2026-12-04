package com.github.avbox.osc.ui

import com.github.avbox.osc.bean.TmdbDetail
import com.github.avbox.osc.bean.TmdbEpisode
import com.github.avbox.osc.data.LineRule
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

/** 追更提醒的展示态（平台侧存储模型 VodFollow 的共享投影）。 */
data class DetailFollowUi(
    val days: Set<Int>,
    val hour: Int,
    val reminderEnabled: Boolean,
)

/** 追更周期建议（来自 TMDB 播出日程）。 */
data class DetailFollowSuggestionUi(val days: Set<Int>, val fromTmdb: Boolean)

/**
 * 详情内容区（DetailContentScreen）对平台侧 VM 的最小契约。
 * 继承选集/TMDB 两个子契约；桌面端可由独立状态容器实现。
 */
interface DetailContentHost : DetailEpisodesHost, DetailTmdbHost {
    val collected: StateFlow<Boolean>
    val followRecord: StateFlow<DetailFollowUi?>
    val followSuggestion: StateFlow<DetailFollowSuggestionUi?>
    val lineRules: StateFlow<Map<String, LineRule>>

    /** 全屏时 Hero 滚动区暂停（用于 Hero 内轮播）。 */
    val rollPaused: StateFlow<Boolean>

    /** 首个命中的源 key（展示源名用）。 */
    val firstsourceKey: String

    fun onPlayCapsuleRequested()
    fun beginEpisodeDownloadSelect()
    fun requestFollowScheduleSuggestion()
    fun clearFollowScheduleSuggestion()
    fun toggleCollect()
    fun saveFollow(days: Set<Int>, hour: Int, reminderEnabled: Boolean)
    fun onFlagClick(flagName: String)
    fun saveLineRules(rules: Map<String, LineRule>)
    fun restoreLineRules()
}
