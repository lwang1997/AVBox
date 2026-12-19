package com.github.avbox.desktop.page

import com.github.avbox.desktop.data.DesktopGraph
import com.github.avbox.osc.bean.Movie
import com.github.avbox.osc.bean.SourceBean
import com.github.avbox.osc.bean.VodInfo
import com.github.avbox.osc.data.EpisodeTotals
import com.github.avbox.osc.data.FollowDays
import com.github.avbox.osc.data.HistoryWriter
import com.github.avbox.osc.data.LineRule
import com.github.avbox.osc.data.LineRuleStore
import com.github.avbox.osc.ui.DetailContentHost
import com.github.avbox.osc.ui.DetailFollowSuggestionUi
import com.github.avbox.osc.ui.DetailFollowUi
import com.github.avbox.osc.ui.TmdbImagesState
import com.github.avbox.osc.ui.TmdbPersonState
import com.github.avbox.osc.ui.TmdbPosterPathState
import com.github.avbox.osc.ui.VodUiSnapshot
import com.github.avbox.osc.api.TmdbApi
import com.github.avbox.osc.api.TmdbPoster
import com.github.avbox.osc.util.TmdbImages
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * 桌面端详情页状态容器：实现共享的 [DetailContentHost] 契约，
 * 数据来自 [com.github.avbox.desktop.data.DesktopSourceClient]（type=1/4 纯 HTTP）。
 *
 * 与手机端 DetailViewModel 的差异（当前裁剪）：
 * - 收藏 / 追剧已接通 `:core` 的 Room 仓储，与手机端读写同一份数据；
 * - 下载暂无引擎；TMDB 演员/更新时间等区块仍为空实现（区块自然隐藏）；
 * - 选集点击直接回调播放（mpv 内置播放）。
 */
internal class DesktopDetailHost(
    source: SourceBean,
    private val videoId: String,
    private val scope: CoroutineScope,
) : DetailContentHost {

    /** 选集点击回调：url + 展示名 + 当前线路全集 + 下标 + 播放用的剧集快照 + 是否音乐模式。 */
    var onPlayEpisode: ((
        url: String,
        label: String,
        episodes: List<VodInfo.VodSeries>,
        index: Int,
        playing: VodInfo,
        music: Boolean,
    ) -> Unit)? = null

    /** 图片类内容（漫画/图片源）：交给详情页内置阅读器，不走视频播放器。 */
    var onPictureEpisode: ((
        url: String,
        label: String,
        episodes: List<VodInfo.VodSeries>,
        index: Int,
        playing: VodInfo,
    ) -> Unit)? = null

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

    // —— 收藏 / 追剧：直接走 :core 的 Room 仓储（与手机端同一套数据层）——
    private val _followRecord = MutableStateFlow<DetailFollowUi?>(null)
    override val followRecord: StateFlow<DetailFollowUi?> = _followRecord.asStateFlow()
    private val _followSuggestion = MutableStateFlow<DetailFollowSuggestionUi?>(null)
    override val followSuggestion: StateFlow<DetailFollowSuggestionUi?> = _followSuggestion.asStateFlow()
    private var libraryObserved = false

    private val _tmdbEpisodeMeta = MutableStateFlow<List<com.github.avbox.osc.bean.TmdbEpisode>?>(null)
    override val tmdbEpisodeMeta: StateFlow<List<com.github.avbox.osc.bean.TmdbEpisode>?> = _tmdbEpisodeMeta.asStateFlow()
    private val _tmdbDetail = MutableStateFlow<com.github.avbox.osc.bean.TmdbDetail?>(null)
    override val tmdbDetail: StateFlow<com.github.avbox.osc.bean.TmdbDetail?> = _tmdbDetail.asStateFlow()
    private val _tmdbDetailSettled = MutableStateFlow(false)
    override val tmdbDetailSettled: StateFlow<Boolean> = _tmdbDetailSettled.asStateFlow()
    private val _tmdbPerson = MutableStateFlow<TmdbPersonState?>(null)
    override val tmdbPerson: StateFlow<TmdbPersonState?> = _tmdbPerson.asStateFlow()
    private val _tmdbLogoPath = MutableStateFlow<String?>(null)
    override val tmdbLogoPath: StateFlow<String?> = _tmdbLogoPath.asStateFlow()
    private val _tmdbHeroImages = MutableStateFlow<TmdbImagesState?>(null)
    override val tmdbHeroImages: StateFlow<TmdbImagesState?> = _tmdbHeroImages.asStateFlow()
    private val _tmdbHeroBackdrops = MutableStateFlow<TmdbImagesState?>(null)
    override val tmdbHeroBackdrops: StateFlow<TmdbImagesState?> = _tmdbHeroBackdrops.asStateFlow()
    private val _tmdbPosterPath = MutableStateFlow<TmdbPosterPathState?>(null)
    override val tmdbPosterPath: StateFlow<TmdbPosterPathState?> = _tmdbPosterPath.asStateFlow()
    override val tmdbPosterStyleCode: StateFlow<Int> = TmdbImages.configEpoch
    private val _tmdbRecommendations = MutableStateFlow<List<com.github.avbox.osc.bean.TmdbRecommendation>?>(null)
    override val tmdbRecommendations: StateFlow<List<com.github.avbox.osc.bean.TmdbRecommendation>?> =
        _tmdbRecommendations.asStateFlow()
    private val _douban = MutableStateFlow<com.github.avbox.osc.bean.DoubanSubjectInfo?>(null)
    override val douban: StateFlow<com.github.avbox.osc.bean.DoubanSubjectInfo?> = _douban.asStateFlow()
    private val _episodeSheet = MutableStateFlow(false)
    override val episodeSheet: StateFlow<Boolean> = _episodeSheet.asStateFlow()
    private val _episodeSelectMode = MutableStateFlow(false)
    override val episodeSelectMode: StateFlow<Boolean> = _episodeSelectMode.asStateFlow()
    private val _selectedEpisodes = MutableStateFlow<Set<Int>>(emptySet())
    override val selectedEpisodes: StateFlow<Set<Int>> = _selectedEpisodes.asStateFlow()
    override val qualityOptions: StateFlow<List<String>> = MutableStateFlow(emptyList())
    override val qualitySelected: StateFlow<Int> = MutableStateFlow(0)

    val info: VodInfo? get() = _vodUi.value?.info

    /**
     * 详情加载成功后建快照；失败返回 false。
     *
     * [seed] 是列表页点进来的那条 [Movie.Video]（一定带 name/pic）。部分站点（如 4KAV）
     * 详情接口只回 `vod_play_from/vod_play_url/vod_content`，**不带 vod_name / vod_pic**，
     * 直接用会导致详情页没有标题和海报（flat 版式下就是全白），所以先拿列表项补齐空字段。
     */
    fun submitVideo(video: Movie.Video?, seed: Movie.Video? = null): Boolean {
        if (video == null) return false
        if (seed != null) video.fillMissingFrom(seed)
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
        // 上次看到的集数：KV 里同步可读，先按它恢复；没有记录再去翻观看记录
        val lastIndex = DesktopLastEpisode.get(sourceBean.key, built.id)
        val seeded = if (lastIndex >= 0) {
            val list = built.seriesMap?.get(built.playFlag).orEmpty()
            if (list.isEmpty()) built else {
                val idx = lastIndex.coerceIn(0, list.size - 1)
                built.copy(playIndex = idx, playNote = list.getOrNull(idx)?.name ?: built.playNote)
            }
        } else {
            built
        }
        _vodUi.value = VodUiSnapshot(rev = 1, info = seeded)
        observeLibrary()
        if (lastIndex < 0) restorePlayedEpisode(built)
        return true
    }

    /**
     * 恢复上次看到第几集：`VodInfo.fromVideo` 只带站点默认值（playIndex=0），
     * 不回填观看记录的话，详情页点播放永远从第一集开始。
     */
    private fun restorePlayedEpisode(built: VodInfo) {
        val vodId = built.id?.takeIf { it.isNotBlank() } ?: return
        scope.launch {
            val record = runCatching {
                DesktopGraph.historyRepository.getVodInfo(sourceBean.key.orEmpty(), vodId)
            }.getOrNull()
            if (record == null) {
                com.github.avbox.osc.util.AppLog.i("echo-detail last-ep miss vodId=" + vodId)
                return@launch
            }
            // 记录里的线路可能已经下线/换配置，不存在就留在站点默认线路上
            val flag = record.playFlag?.takeIf { built.seriesMap?.containsKey(it) == true }
                ?: built.playFlag
            val list = built.seriesMap?.get(flag).orEmpty()
            if (list.isEmpty()) return@launch
            val index = record.playIndex.coerceIn(0, list.size - 1)
            com.github.avbox.osc.util.AppLog.i(
                "echo-detail last-ep hit vodId=" + vodId + " flag=" + flag + " index=" + index +
                    " eps=" + list.size,
            )
            DesktopLastEpisode.remember(sourceBean.key, vodId, index)
            updateInfo { current ->
                // 用户已经自己点过线路或集数时不再覆盖
                if (current.id != built.id) {
                    current
                } else if (current.playFlag != built.playFlag || current.playIndex != 0) {
                    current
                } else {
                    current.copy(
                        playFlag = flag,
                        playIndex = index,
                        playNote = list.getOrNull(index)?.name ?: current.playNote,
                    )
                }
            }
        }
    }

    /** 订阅收藏 / 追剧两个 Room 流：外部（记录页、追剧页）改动后详情页会跟着刷新。 */
    private fun observeLibrary() {
        if (libraryObserved) return
        libraryObserved = true
        val cid = DesktopGraph.collectRepository.currentCid()
        scope.launch {
            DesktopGraph.collectRepository.observeAll().collect { list ->
                _collected.value = list.any {
                    it.sourceKey == sourceBean.key &&
                        it.vodId == videoId &&
                        (it.cid.isNullOrEmpty() || it.cid == cid)
                }
            }
        }
        scope.launch {
            DesktopGraph.followRepository.observeAll().collect { list ->
                val record = list.firstOrNull {
                    it.sourceKey == sourceBean.key &&
                        it.vodId == videoId &&
                        (it.cid.isNullOrEmpty() || it.cid == cid)
                }
                _followRecord.value = record?.let {
                    DetailFollowUi(
                        days = FollowDays.decode(it.updateDays),
                        hour = it.updateHour,
                        reminderEnabled = it.reminderEnabled,
                    )
                }
            }
        }
    }

    // —— 详情内容区交互 ——

    override fun onPlayCapsuleRequested() {
        val info = info ?: return
        val flag = info.playFlag ?: return
        val list = info.seriesMap?.get(flag).orEmpty()
        val index = info.playIndex.coerceIn(0, (list.size - 1).coerceAtLeast(0))
        com.github.avbox.osc.util.AppLog.i(
            "echo-detail play capsule index=" + index + " flag=" + flag + " eps=" + list.size,
        )
        playAt(list, index)
    }

    override fun onFlagClick(flagName: String) {
        updateInfo { it.copy(playFlag = flagName, playIndex = 0) }
    }

    override fun toggleCollect() {
        val info = info ?: return
        val target = !_collected.value
        _collected.value = target
        scope.launch {
            if (target) {
                DesktopGraph.collectRepository.insertVodCollect(sourceBean.key, info)
            } else {
                DesktopGraph.collectRepository.deleteVodCollect(sourceBean.key, info)
            }
        }
    }

    override fun saveFollow(days: Set<Int>, hour: Int, reminderEnabled: Boolean) {
        val info = info ?: return
        scope.launch {
            DesktopGraph.followRepository.upsert(sourceBean.key, info, days, hour)
            val record = DesktopGraph.followRepository.find(sourceBean.key, info.id)
            if (record != null && record.reminderEnabled != reminderEnabled) {
                DesktopGraph.followRepository.setReminderEnabled(record.id, reminderEnabled)
            }
        }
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

    /**
     * 音乐入口：按当前线路与当前集直接以音乐模式打开播放器。
     * 与手机端 DetailScreen 的 onMusic 行为一致（不额外解析，交给播放器）。
     */
    fun playMusic() {
        val current = info ?: return
        val flag = current.playFlag ?: return
        val list = current.seriesMap?.get(flag).orEmpty()
        if (list.isEmpty()) return
        playAt(list, current.playIndex.coerceIn(0, list.lastIndex), music = true)
    }

    private fun playAt(list: List<VodInfo.VodSeries>, index: Int, music: Boolean = false) {
        val current = info ?: return
        val episode = list.getOrNull(index) ?: return
        val label = episode.name?.takeIf { it.isNotBlank() } ?: "第${index + 1}集"
        // 与手机端一致：点开选集即写入观看记录（含当前集备注），记录页/继续观看据此展示
        // 同时补齐 TMDB 引用，播放页据此查询 TheIntroDB 片头/片尾时间轴
        val playing = enrichTmdbRef(current.copy(playIndex = index, playNote = label))
        updateInfo { it.copy(playIndex = index, playNote = label) }
        // 记住这一集：下次进详情页直接落在同一集（同步 KV，不依赖观看记录的异步查询）
        DesktopLastEpisode.remember(firstsourceKey, current.id, index)
        EpisodeTotals.putFromVod(playing)
        HistoryWriter.write(firstsourceKey, playing)
        if (isPictureVod(playing)) {
            onPictureEpisode?.invoke(episode.url.orEmpty(), label, list, index, playing)
        } else {
            onPlayEpisode?.invoke(episode.url.orEmpty(), label, list, index, playing, music)
        }
    }

    /** 与手机端 `DetailViewModel.isPictureVod` 同口径：`player` 标识 + 漫画站点兜底。 */
    private fun isPictureVod(info: VodInfo): Boolean {
        val player = info.player?.trim()?.lowercase()
        if (player == "pics" || player == "pic" || player == "画" || player?.contains("picture") == true) {
            return true
        }
        val source = sourceBean
        if (source.genre.equals("comic", ignoreCase = true)) return true
        return source.name.orEmpty().contains("漫画")
    }

    /** 播放时把已解析的 TMDB 详情/分集信息补进 [VodInfo]（对齐手机端 `DetailViewModel.enrichTmdbRef`）。 */
    private fun enrichTmdbRef(info: VodInfo): VodInfo {
        val detail = _tmdbDetail.value
        if (detail == null || detail.id <= 0) {
            return info.copy(tmdbId = 0, tmdbSeason = 0, tmdbEpisode = 0, tmdbMediaType = "")
        }
        val episode = _tmdbEpisodeMeta.value?.getOrNull(info.playIndex)
        return info.copy(
            tmdbId = detail.id,
            tmdbMediaType = detail.mediaType.ifEmpty { TmdbApi.MEDIA_TV },
            tmdbSeason = episode?.seasonNumber ?: 0,
            tmdbEpisode = episode?.episodeNumber ?: 0,
        )
    }

    // —— TMDB 区块（与手机端 DetailViewModel 同一套 TmdbPoster 缓存/解析链路）——

    private var tmdbDetailKey: List<Any?>? = null
    private var tmdbLogoKey: List<Any?>? = null
    private var tmdbEpisodeMetaKey: List<Any?>? = null
    private var tmdbRecommendationsKey: List<Any?>? = null
    private var doubanKey: List<Any?>? = null

    override fun ensureTmdbRecommendations(name: String?, altName: String?, year: Int) {
        if (name.isNullOrBlank()) {
            _tmdbRecommendations.value = null
            tmdbRecommendationsKey = null
            return
        }
        val epoch = TmdbImages.configEpoch.value
        val key = listOf(name, altName, year, epoch)
        if (tmdbRecommendationsKey == key) return
        tmdbRecommendationsKey = key
        val cached = TmdbPoster.cachedRecommendations(name, year, altName)
        _tmdbRecommendations.value = cached
        if (cached == null) {
            scope.launch {
                val resolved = TmdbPoster.resolveRecommendations(name, year, altName)
                if (tmdbRecommendationsKey == key) _tmdbRecommendations.value = resolved
            }
        }
    }

    override fun ensureDouban(
        name: String?,
        year: Int,
        sourceSubjectId: String?,
        sourceScore: String?,
    ) {
        if (name.isNullOrBlank()) {
            _douban.value = null
            doubanKey = null
            return
        }
        val key = listOf(name, year, sourceSubjectId, sourceScore)
        if (doubanKey == key) return
        doubanKey = key
        _douban.value = com.github.avbox.osc.bean.DoubanSubjectInfo(
            subjectId = sourceSubjectId.orEmpty(),
            score = sourceScore,
            comments = emptyList(),
        )
        scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val subjectId = com.github.avbox.osc.api.DoubanApi.resolveSubjectId(name, year, sourceSubjectId)
            // subject 无论源站是否带分都要拉：genres/actors/intro 是 TMDB 缺失时的回退数据（带 7 天缓存）。
            val subject = subjectId?.let { com.github.avbox.osc.api.DoubanApi.subject(it) }
            val comments = subjectId?.let { com.github.avbox.osc.api.DoubanApi.interests(it) }.orEmpty()
            if (doubanKey == key) {
                _douban.value = com.github.avbox.osc.bean.DoubanSubjectInfo(
                    subjectId = subjectId.orEmpty(),
                    score = sourceScore?.takeIf { it.isNotBlank() } ?: subject?.score,
                    comments = comments,
                    genres = subject?.genres.orEmpty(),
                    actors = subject?.actors.orEmpty(),
                    intro = subject?.intro.orEmpty(),
                )
            }
        }
    }


    override fun ensureTmdbDetail(name: String?, altName: String?, year: Int) {
        if (name.isNullOrBlank()) {
            _tmdbDetail.value = null
            tmdbDetailKey = null
            _tmdbDetailSettled.value = true
            return
        }
        val epoch = TmdbImages.configEpoch.value
        val key = listOf(name, altName, year, epoch)
        if (tmdbDetailKey == key) return
        tmdbDetailKey = key
        val cached = TmdbPoster.cachedDetail(name, year, altName)
        _tmdbDetail.value = cached
        if (cached != null) {
            _tmdbDetailSettled.value = true
        } else {
            // 请求中先标未落定：豆瓣回退展示等落定后再出，避免先闪豆瓣再换回 TMDB。
            _tmdbDetailSettled.value = false
            scope.launch {
                val resolved = TmdbPoster.resolveDetail(name, year, altName)
                if (tmdbDetailKey == key) {
                    _tmdbDetail.value = resolved
                    _tmdbDetailSettled.value = true
                }
            }
        }
    }

    override fun ensureTmdbPerson(id: Int) {
        if (id <= 0) {
            _tmdbPerson.value = null
            return
        }
        val epoch = TmdbImages.configEpoch.value
        val existing = _tmdbPerson.value
        if (existing?.id == id && existing.epoch == epoch) return
        val cached = TmdbPoster.cachedPerson(id)
        _tmdbPerson.value = TmdbPersonState(id, epoch, cached, cached == null)
        if (cached == null) {
            scope.launch {
                val resolved = TmdbPoster.resolvePerson(id)
                val current = _tmdbPerson.value
                if (current?.id == id && current.epoch == epoch) {
                    _tmdbPerson.value = TmdbPersonState(id, epoch, resolved, false)
                }
            }
        }
    }

    override fun ensureTmdbLogo(title: String?, altTitle: String?, year: Int) {
        if (title.isNullOrBlank() || !TmdbImages.isLogoEnabled()) {
            clearTmdbLogo()
            return
        }
        val epoch = TmdbImages.configEpoch.value
        val key = listOf(title, altTitle, year, epoch)
        if (tmdbLogoKey == key) return
        tmdbLogoKey = key
        val cached = TmdbPoster.cachedLogo(title, year, altTitle)
        _tmdbLogoPath.value = cached
        if (cached == null) {
            scope.launch {
                val resolved = TmdbPoster.resolveLogo(title, year, altTitle)
                if (tmdbLogoKey == key) _tmdbLogoPath.value = resolved
            }
        }
    }

    override fun clearTmdbLogo() {
        _tmdbLogoPath.value = null
        tmdbLogoKey = null
    }

    override fun ensureTmdbHeroImages(title: String?, altTitle: String?, year: Int) {
        ensureTmdbImages(title, altTitle, year, _tmdbHeroImages) { n, y, alt -> TmdbPoster.resolveImages(n, y, alt) }
    }

    override fun ensureTmdbHeroBackdrops(title: String?, altTitle: String?, year: Int) {
        ensureTmdbImages(title, altTitle, year, _tmdbHeroBackdrops) { n, y, alt -> TmdbPoster.resolveBackdrops(n, y, alt) }
    }

    override fun ensureTmdbPosterPath(title: String?, altTitle: String?, year: Int) {
        val key = listOf(title, altTitle, year, TmdbImages.configEpoch.value)
        if (title.isNullOrBlank() || !TmdbImages.isActive()) {
            _tmdbPosterPath.value = TmdbPosterPathState(key, "")
            return
        }
        if (_tmdbPosterPath.value?.key == key) return
        val cached = TmdbPoster.cachedPoster(title, year, altTitle) ?: ""
        _tmdbPosterPath.value = TmdbPosterPathState(key, cached)
        if (cached.isEmpty()) {
            scope.launch {
                val resolved = TmdbPoster.resolvePoster(title, year, altTitle) ?: ""
                if (_tmdbPosterPath.value?.key == key) {
                    _tmdbPosterPath.value = TmdbPosterPathState(key, resolved)
                }
            }
        }
    }

    override fun ensureTmdbEpisodeMeta(
        name: String?,
        altName: String?,
        year: Int,
        episodeCount: Int,
        seasonHint: Int?,
        sourceOrder: List<Int>,
    ) {
        if (name.isNullOrBlank() || episodeCount <= 0) {
            _tmdbEpisodeMeta.value = null
            tmdbEpisodeMetaKey = null
            return
        }
        val epoch = TmdbImages.configEpoch.value
        val key = listOf(name, altName, year, episodeCount, seasonHint, sourceOrder, epoch)
        if (tmdbEpisodeMetaKey == key) return
        tmdbEpisodeMetaKey = key
        val cached = TmdbPoster.cachedEpisodeMeta(name, episodeCount, seasonHint, sourceOrder, altName)
        _tmdbEpisodeMeta.value = cached
        if (cached == null) {
            scope.launch {
                val resolved = TmdbPoster.resolveEpisodeMeta(name, year, episodeCount, seasonHint, sourceOrder, altName)
                if (tmdbEpisodeMetaKey == key) _tmdbEpisodeMeta.value = resolved
            }
        }
    }

    private fun ensureTmdbImages(
        title: String?,
        altTitle: String?,
        year: Int,
        target: MutableStateFlow<TmdbImagesState?>,
        resolve: suspend (String, Int, String?) -> List<String>,
    ) {
        if (title.isNullOrBlank()) {
            target.value = null
            return
        }
        val key = listOf(title, altTitle, year, TmdbImages.configEpoch.value)
        if (target.value?.key == key) return
        val cachedPaths = when (target) {
            _tmdbHeroImages -> TmdbPoster.cachedImages(title, year, altTitle)
            else -> TmdbPoster.cachedBackdrops(title, year, altTitle)
        }
        target.value = TmdbImagesState(key, cachedPaths)
        if (cachedPaths == null) {
            scope.launch {
                val resolved = resolve(title, year, altTitle)
                if (target.value?.key == key) target.value = TmdbImagesState(key, resolved)
            }
        }
    }

    // —— 下载：选集弹层 + 批量选择状态（真正的入队在详情页完成）——

    override fun beginEpisodeDownloadSelect() {
        val current = info ?: return
        if (current.seriesMap.isNullOrEmpty()) return
        showEpisodeSheet()
        startEpisodeSelect(current.playIndex.coerceAtLeast(0))
    }

    override fun requestFollowScheduleSuggestion() = Unit
    override fun clearFollowScheduleSuggestion() = Unit
    override fun seasonHintFor(name: String?, flag: String?): Int? = TmdbApi.parseSeasonHint(name)
    override fun showEpisodeSheet() {
        _episodeSheet.value = true
    }

    override fun dismissEpisodeSheet() {
        _episodeSheet.value = false
    }

    override fun startEpisodeSelect(index: Int) {
        _episodeSelectMode.value = true
        _selectedEpisodes.value = setOf(index)
    }

    override fun toggleEpisodeSelect(index: Int) {
        val current = _selectedEpisodes.value
        _selectedEpisodes.value = if (current.contains(index)) current - index else current + index
    }

    override fun selectAllEpisodes() {
        val current = info ?: return
        _selectedEpisodes.value = current.seriesMap?.get(current.playFlag).orEmpty().indices.toSet()
    }

    override fun exitEpisodeSelect() {
        _episodeSelectMode.value = false
        _selectedEpisodes.value = emptySet()
    }

    override fun switchQuality(position: Int) = Unit

    private fun updateInfo(transform: (VodInfo) -> VodInfo) {
        val snapshot = _vodUi.value ?: return
        _vodUi.value = snapshot.copy(rev = snapshot.rev + 1, info = transform(snapshot.info))
    }
}

/**
 * 用列表项的字段补齐详情响应里缺失的字段（只填空，不覆盖详情已有的值）。
 *
 * 站点接口不规范时详情经常只回播放信息，标题/海报要靠列表项带进来。
 */
private fun Movie.Video.fillMissingFrom(seed: Movie.Video) {
    if (name.isNullOrBlank()) name = seed.name
    if (pic.isNullOrBlank()) pic = seed.pic
    if (en.isNullOrBlank()) en = seed.en
    if (type.isNullOrBlank()) type = seed.type
    if (area.isNullOrBlank()) area = seed.area
    if (lang.isNullOrBlank()) lang = seed.lang
    if (year <= 0) year = seed.year
    if (note.isNullOrBlank()) note = seed.note
    if (state.isNullOrBlank()) state = seed.state
    if (actor.isNullOrBlank()) actor = seed.actor
    if (director.isNullOrBlank()) director = seed.director
    if (des.isNullOrBlank()) des = seed.des
    if (sourceKey.isNullOrBlank()) sourceKey = seed.sourceKey
}
