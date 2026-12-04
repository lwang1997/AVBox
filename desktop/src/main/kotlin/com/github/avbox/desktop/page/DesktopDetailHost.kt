package com.github.avbox.desktop.page

import com.github.avbox.osc.bean.Movie
import com.github.avbox.osc.bean.SourceBean
import com.github.avbox.osc.bean.VodInfo
import com.github.avbox.osc.data.LineRule
import com.github.avbox.osc.data.LineRuleStore
import com.github.avbox.osc.ui.DetailContentHost
import com.github.avbox.osc.ui.DetailFollowSuggestionUi
import com.github.avbox.osc.ui.DetailFollowUi
import com.github.avbox.osc.ui.TmdbImagesState
import com.github.avbox.osc.ui.TmdbPersonState
import com.github.avbox.osc.ui.TmdbPosterPathState
import com.github.avbox.osc.ui.VodUiSnapshot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 桌面端详情页状态容器：实现共享的 [DetailContentHost] 契约，
 * 数据来自 [com.github.avbox.desktop.data.DesktopSourceClient]（type=1/4 纯 HTTP）。
 *
 * 与手机端 DetailViewModel 的差异（当前裁剪）：
 * - 收藏/追更/下载/TMDB 区块暂无数据层，状态为空实现（UI 结构不变，区块自然隐藏）；
 * - 选集点击直接回调播放（mpv 内置播放）。
 */
internal class DesktopDetailHost(
    source: SourceBean,
    private val videoId: String,
) : DetailContentHost {

    /** 选集点击回调：url + 展示名 + 当前线路全集 + 下标。 */
    var onPlayEpisode: ((url: String, label: String, episodes: List<VodInfo.VodSeries>, index: Int) -> Unit)? = null

    private val _vodUi = MutableStateFlow<VodUiSnapshot?>(null)
    override val vodUi: StateFlow<VodUiSnapshot?> = _vodUi.asStateFlow()

    private val _lineRules = MutableStateFlow<Map<String, LineRule>>(emptyMap())
    override val lineRules: StateFlow<Map<String, LineRule>> = _lineRules.asStateFlow()

    private val _collected = MutableStateFlow(false)
    override val collected: StateFlow<Boolean> = _collected.asStateFlow()

    private val _rollPaused = MutableStateFlow(false)
    override val rollPaused: StateFlow<Boolean> = _rollPaused.asStateFlow()

    override val firstsourceKey: String = source.key.orEmpty()
    val sourceBean: SourceBean = source

    private val _episodeListWide = MutableStateFlow(false)
    override val episodeListWide: StateFlow<Boolean> = _episodeListWide.asStateFlow()

    // —— 暂无数据层的空实现 ——
    override val followRecord: StateFlow<DetailFollowUi?> = MutableStateFlow(null)
    override val followSuggestion: StateFlow<DetailFollowSuggestionUi?> = MutableStateFlow(null)
    override val tmdbEpisodeMeta: StateFlow<List<com.github.avbox.osc.bean.TmdbEpisode>?> = MutableStateFlow(null)
    override val tmdbDetail: StateFlow<com.github.avbox.osc.bean.TmdbDetail?> = MutableStateFlow(null)
    override val tmdbPerson: StateFlow<TmdbPersonState?> = MutableStateFlow(null)
    override val tmdbLogoPath: StateFlow<String?> = MutableStateFlow(null)
    override val tmdbHeroImages: StateFlow<TmdbImagesState?> = MutableStateFlow(null)
    override val tmdbHeroBackdrops: StateFlow<TmdbImagesState?> = MutableStateFlow(null)
    override val tmdbPosterPath: StateFlow<TmdbPosterPathState?> = MutableStateFlow(null)
    override val tmdbPosterStyleCode: StateFlow<Int> = MutableStateFlow(0)
    override val episodeSheet: StateFlow<Boolean> = MutableStateFlow(false)
    override val episodeSelectMode: StateFlow<Boolean> = MutableStateFlow(false)
    override val selectedEpisodes: StateFlow<Set<Int>> = MutableStateFlow(emptySet())
    override val qualityOptions: StateFlow<List<String>> = MutableStateFlow(emptyList())
    override val qualitySelected: StateFlow<Int> = MutableStateFlow(0)

    val info: VodInfo? get() = _vodUi.value?.info

    /** 详情加载成功后建快照；失败返回 false。 */
    fun submitVideo(video: Movie.Video?): Boolean {
        if (video == null) return false
        val built = VodInfo.fromVideo(video).let { base ->
            base.copy(
                id = video.id ?: videoId,
                sourceKey = sourceBean.key,
                sourceName = sourceBean.name ?: sourceBean.key.orEmpty(),
                playFlag = base.seriesFlags?.firstOrNull()?.name,
                playIndex = 0,
            )
        }
        if (built.seriesMap.isNullOrEmpty()) return false
        _lineRules.value = LineRuleStore.rulesFor(sourceBean.key)
        _vodUi.value = VodUiSnapshot(rev = 1, info = built)
        return true
    }

    // —— 详情内容区交互 ——

    override fun onPlayCapsuleRequested() {
        val info = info ?: return
        val flag = info.playFlag ?: return
        val list = info.seriesMap?.get(flag).orEmpty()
        val index = info.playIndex.coerceIn(0, (list.size - 1).coerceAtLeast(0))
        playAt(list, index)
    }

    override fun onFlagClick(flagName: String) {
        updateInfo { it.copy(playFlag = flagName, playIndex = 0) }
    }

    override fun toggleCollect() {
        _collected.value = !_collected.value
    }

    override fun saveLineRules(rules: Map<String, LineRule>) {
        LineRuleStore.save(info?.sourceKey, rules)
        _lineRules.value = rules
        // 隐藏当前线路时回退到首个可见线路
        val info = info ?: return
        val flags = info.seriesFlags.orEmpty().mapNotNull { it.name }.filter { it.isNotEmpty() }
        val visible = com.github.avbox.osc.data.LineRules.orderedFlags(flags, rules)
        if (info.playFlag !in visible && visible.isNotEmpty()) {
            updateInfo { it.copy(playFlag = visible.first(), playIndex = 0) }
        }
    }

    override fun restoreLineRules() {
        LineRuleStore.clear(info?.sourceKey)
        _lineRules.value = emptyMap()
    }

    override fun toggleReverse() {
        updateInfo { info ->
            val map = info.seriesMap ?: return@updateInfo info
            for (series in map.values) series.reverse()
            info.copy(reverseSort = !info.reverseSort)
        }
    }

    override fun toggleEpisodeListStyle() {
        _episodeListWide.value = !_episodeListWide.value
    }

    // —— 选集 ——

    override fun onEpisodeClick(position: Int) {
        val info = info ?: return
        val flag = info.playFlag ?: return
        val list = info.seriesMap?.get(flag).orEmpty()
        playAt(list, position)
    }

    private fun playAt(list: List<VodInfo.VodSeries>, index: Int) {
        val episode = list.getOrNull(index) ?: return
        val label = episode.name?.takeIf { it.isNotBlank() } ?: "第${index + 1}集"
        onPlayEpisode?.invoke(episode.url.orEmpty(), label, list, index)
    }

    // —— 下载/追更/TMDB/投屏：桌面暂无对应数据层，空实现 ——

    override fun beginEpisodeDownloadSelect() = Unit
    override fun requestFollowScheduleSuggestion() = Unit
    override fun clearFollowScheduleSuggestion() = Unit
    override fun saveFollow(days: Set<Int>, hour: Int, reminderEnabled: Boolean) = Unit
    override fun seasonHintFor(name: String?, flag: String?): Int? = null
    override fun ensureTmdbEpisodeMeta(
        name: String?, altName: String?, year: Int,
        episodeCount: Int, seasonHint: Int?, sourceOrder: List<Int>,
    ) = Unit
    override fun showEpisodeSheet() = Unit
    override fun dismissEpisodeSheet() = Unit
    override fun startEpisodeSelect(index: Int) = Unit
    override fun toggleEpisodeSelect(index: Int) = Unit
    override fun selectAllEpisodes() = Unit
    override fun exitEpisodeSelect() = Unit
    override fun switchQuality(position: Int) = Unit
    override fun ensureTmdbDetail(name: String?, altName: String?, year: Int) = Unit
    override fun ensureTmdbPerson(id: Int) = Unit
    override fun ensureTmdbLogo(title: String?, altTitle: String?, year: Int) = Unit
    override fun clearTmdbLogo() = Unit
    override fun ensureTmdbHeroImages(title: String?, altTitle: String?, year: Int) = Unit
    override fun ensureTmdbHeroBackdrops(title: String?, altTitle: String?, year: Int) = Unit
    override fun ensureTmdbPosterPath(title: String?, altTitle: String?, year: Int) = Unit

    private fun updateInfo(transform: (VodInfo) -> VodInfo) {
        val snapshot = _vodUi.value ?: return
        _vodUi.value = snapshot.copy(rev = snapshot.rev + 1, info = transform(snapshot.info))
    }
}
