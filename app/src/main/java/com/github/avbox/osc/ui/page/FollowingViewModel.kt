package com.github.avbox.osc.ui.page

import com.github.avbox.osc.api.ApiConfig
import com.github.avbox.osc.api.AppBootstrap
import com.github.avbox.osc.api.FollowTmdbRefresh
import com.github.avbox.osc.api.SiteHealthChecker
import com.github.avbox.osc.api.TmdbPoster
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.github.avbox.osc.bean.AbsXml
import com.github.avbox.osc.bean.FollowTmdbInfo
import com.github.avbox.osc.bean.Movie
import com.github.avbox.osc.bean.SiteHealth
import com.github.avbox.osc.bean.TmdbPosterCache
import com.github.avbox.osc.bean.VodInfo
import com.github.avbox.osc.data.AppGraph
import com.github.avbox.osc.data.EpisodeTotals
import com.github.avbox.osc.data.FollowDays
import com.github.avbox.osc.data.FollowRepository
import com.github.avbox.osc.data.FollowSiteInfo
import com.github.avbox.osc.data.FollowWatched
import com.github.avbox.osc.data.HistoryRepository
import com.github.avbox.osc.data.PlaybackProgress
import com.github.avbox.osc.data.VodFollow
import com.github.avbox.osc.event.UiChange
import com.github.avbox.osc.event.UiEvents
import com.github.avbox.osc.follow.FollowReminderNotifier
import com.github.avbox.osc.sourcedata.SourceViewModel
import com.github.avbox.osc.util.AppContextHolder
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.HistoryHelper
import com.github.avbox.osc.util.SearchKeywords
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal class FollowingViewModel(
    private val follows: FollowRepository = AppGraph.followRepository,
    private val history: HistoryRepository = AppGraph.historyRepository,
) : ViewModel(), TmdbPosterCache {

    override fun tmdbCachedPoster(name: String?, year: Int, altName: String?): String? =
        TmdbPoster.cachedPoster(name, year, altName)

    private val _loading = MutableStateFlow(true)
    val loading = _loading.asStateFlow()
    private val _refreshing = MutableStateFlow(false)
    val refreshing = _refreshing.asStateFlow()
    private val _items = MutableStateFlow<List<FollowListEntry>>(emptyList())
    val items = _items.asStateFlow()
    private val entries = MutableStateFlow<List<FollowListEntry>>(emptyList())
    private val _episodeTotals = MutableStateFlow<Map<String, Int>>(emptyMap())
    val episodeTotals = _episodeTotals.asStateFlow()
    private val _playedPercents = MutableStateFlow<Map<String, Int>>(emptyMap())
    val playedPercents = _playedPercents.asStateFlow()
    private val _today = MutableStateFlow(FollowDays.todayIndex())
    val today = _today.asStateFlow()

    private val _selectedDay = MutableStateFlow<Int?>(null)
    val selectedDay = _selectedDay.asStateFlow()
    private val _editMode = MutableStateFlow(false)
    val editMode = _editMode.asStateFlow()
    private val _selected = MutableStateFlow<Set<Int>>(emptySet())
    val selected = _selected.asStateFlow()

    private val historyTick = MutableStateFlow(0)

    /** Room 实体快照：站点集数核对需要实体本身（共享模型是只读投影）。 */
    private val rawFollows = MutableStateFlow<List<VodFollow>>(emptyList())

    private val _rebind = MutableStateFlow<RebindState?>(null)
    val rebind = _rebind.asStateFlow()
    private val searchCaller = SourceViewModel()
    private var rebindToken = 0

    /** 当前在途的搜索代次（token#候选序号）；迟到回包按它丢弃。 */
    @Volatile
    private var rebindAttemptToken: String? = null

    @Volatile
    private var rebindWaiter: CompletableDeferred<List<Movie.Video>>? = null

    private val _siteTotals = MutableStateFlow<Map<String, Int>>(emptyMap())
    val siteTotals = _siteTotals.asStateFlow()

    /** 站点质量，与首页站点列表同源。 */
    val siteHealth: StateFlow<Map<String, SiteHealth>> get() = SiteHealthChecker.results
    private val siteCheckRunning = java.util.concurrent.atomic.AtomicBoolean(false)
    private var siteDetailToken = 0
    private var siteDetailWaiter: CompletableDeferred<AbsXml?>? = null

    init {
        observeHistoryChanges()
        viewModelScope.launch {
            searchCaller.searchResult.flow.collect { onRebindSearchResult(it) }
        }
        viewModelScope.launch {
            searchCaller.detailResult.flow.collect { data ->
                val waiter = siteDetailWaiter ?: return@collect
                if (data != null && data.detailToken == siteDetailToken) waiter.complete(data)
            }
        }
        _siteTotals.value = FollowSiteInfo.totals()
        viewModelScope.launch(Dispatchers.IO) {
            combine(follows.observeAll(), historyTick) { list, _ -> list }
                .onEach { rawFollows.value = it }
                .map { list -> list.map { follow -> FollowListEntry(follow.toRowModel(), resolveHistory(follow), emptySet()) } }
                .collect {
                    entries.value = it
                    _episodeTotals.value = EpisodeTotals.snapshot()
                }
        }
        viewModelScope.launch(Dispatchers.IO) {
            combine(entries, FollowWatched.state, FollowWatched.skipState) { list, watched, skip ->
                list.map { entry ->
                    val owner = FollowWatched.ownerOf(entry.follow.sourceKey, entry.follow.vodId)
                    entry.copy(
                        watchedDays = watched[owner].orEmpty(),
                        skipDays = skip[owner].orEmpty(),
                    )
                }
            }.collect {
                _items.value = it
                _loading.value = false
                maybeCheckSiteUpdates()
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            PlaybackProgress.percents.collect { map ->
                _playedPercents.value = if (HistoryHelper.isIncognito()) emptyMap() else map
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            AppBootstrap.subscriptionCid.drop(1).collect { historyTick.value++ }
        }
        viewModelScope.launch {
            AppBootstrap.state.collect { boot ->
                if (boot is AppBootstrap.Boot.Ready) historyTick.value++
            }
        }
    }

    private fun observeHistoryChanges() {
        viewModelScope.launch {
            UiEvents.changes.collect { change ->
                if (change is UiChange.HistoryChanged) historyTick.value++
            }
        }
    }

    fun refresh() {
        _today.value = FollowDays.todayIndex()
        historyTick.value++
        maybeCheckSiteUpdates()
    }

    /** 下拉刷新：强制重拉 TMDB 更新信息，完成后重载本地列表。 */
    fun refreshFromPull() {
        if (_refreshing.value) return
        _refreshing.value = true
        maybeCheckSiteUpdates(force = true)
        refresh()
        FollowTmdbRefresh.refreshNow {
            refresh()
            _refreshing.value = false
        }
    }

    /**
     * 没有 TMDB 更新信息的追剧，从绑定站点拉详情核对集数。
     * 每条按 [SITE_CHECK_INTERVAL_MS] 节流，逐条请求避免同时打满站点。
     */
    fun maybeCheckSiteUpdates(force: Boolean = false) {
        if (HistoryHelper.isIncognito()) return
        val follows = rawFollows.value
        if (follows.none { needsSiteUpdate(it) }) return
        if (!siteCheckRunning.compareAndSet(false, true)) return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                for (follow in follows) {
                    if (!needsSiteUpdate(follow)) continue
                    val owner = EpisodeTotals.key(follow.sourceKey, follow.vodId)
                    val now = System.currentTimeMillis()
                    if (!force && now - FollowSiteInfo.checkedAt(owner) < SITE_CHECK_INTERVAL_MS) continue
                    checkSiteEpisodes(follow)
                    _siteTotals.value = FollowSiteInfo.totals()
                    delay(SITE_CHECK_GAP_MS)
                }
            } finally {
                siteCheckRunning.set(false)
            }
        }
    }

    private fun needsSiteUpdate(follow: VodFollow): Boolean {
        if (follow.sourceKey.isNullOrBlank() || follow.vodId.isNullOrBlank()) return false
        val tmdb = FollowTmdbInfo.decode(follow.tmdbInfo)
        return tmdb == null || (tmdb.displayUpdateEpisode <= 0 && tmdb.totalEpisodes <= 0)
    }

    private suspend fun checkSiteEpisodes(follow: VodFollow) {
        val sourceKey = follow.sourceKey ?: return
        val vodId = follow.vodId ?: return
        val owner = EpisodeTotals.key(sourceKey, vodId)
        val token = ++siteDetailToken
        val waiter = CompletableDeferred<AbsXml?>()
        siteDetailWaiter = waiter
        try {
            searchCaller.getDetail(sourceKey, vodId, false, token)
            val data = withTimeoutOrNull(SITE_DETAIL_TIMEOUT_MS) { waiter.await() }
            val video = data?.movie?.videoList?.firstOrNull()
            if (video != null) {
                val vod = VodInfo.fromVideo(video)
                val total = vod.seriesMap.orEmpty().values
                    .mapNotNull { EpisodeTotals.episodeCount(it.map { series -> series.name }) }
                    .maxOrNull()
                if (total != null) {
                    FollowSiteInfo.putTotal(owner, total)
                    EpisodeTotals.put(sourceKey, vodId, total)
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (ignored: Throwable) {
            // 单条站点失败不影响其余追剧
        } finally {
            if (siteDetailWaiter === waiter) siteDetailWaiter = null
            FollowSiteInfo.markChecked(owner, System.currentTimeMillis())
        }
    }

    private suspend fun resolveHistory(follow: VodFollow): VodInfo? =
        if (HistoryHelper.isIncognito()) {
            null
        } else {
            history.getVodInfo(follow.sourceKey.orEmpty(), follow.vodId.orEmpty())
        }

    fun setReminder(id: Int, enabled: Boolean) {
        val context = AppContextHolder.context()
        viewModelScope.launch(Dispatchers.IO) {
            follows.setReminderEnabled(id, enabled)
            if (!enabled && context != null) FollowReminderNotifier.cancel(context, id)
        }
    }

    fun setWatched(id: Int, watched: Boolean) {
        val entry = _items.value.firstOrNull { it.follow.id == id } ?: return
        val days = targetDays(entry)
        if (days.isEmpty()) return
        val owner = FollowWatched.ownerOf(entry.follow.sourceKey, entry.follow.vodId)
        val updated = if (watched) entry.watchedDays + days else entry.watchedDays - days
        _items.value = _items.value.map { if (it.follow.id == id) it.copy(watchedDays = updated) else it }
        viewModelScope.launch(Dispatchers.IO) {
            val week = FollowWatched.weekStart()
            if (watched) {
                FollowWatched.mark(owner, days, week)
                FollowWatched.clearSkip(owner, days, week)
            } else {
                FollowWatched.clear(owner, days, week)
                FollowWatched.markSkip(owner, days, week)
            }
        }
    }

    private fun targetDays(entry: FollowListEntry): Set<Int> =
        _selectedDay.value?.let { setOf(it) } ?: FollowDays.decode(entry.follow.updateDays)

    fun selectDay(day: Int?) {
        _selectedDay.value = day
    }

    fun enterEdit(id: Int? = null) {
        _editMode.value = true
        _selected.value = if (id == null) emptySet() else setOf(id)
    }

    fun exitEdit() {
        _editMode.value = false
        _selected.value = emptySet()
    }

    fun toggleSelected(id: Int) {
        _selected.value = if (id in _selected.value) _selected.value - id else _selected.value + id
    }

    fun pruneSelection(ids: Set<Int>) {
        val pruned = _selected.value.intersect(ids)
        if (pruned.size != _selected.value.size) _selected.value = pruned
        if (ids.isEmpty()) _editMode.value = false
    }

    fun deleteSelected() {
        val ids = _selected.value.toList()
        if (ids.isEmpty()) return
        exitEdit()
        viewModelScope.launch(Dispatchers.IO) {
            follows.deleteSelected(ids)
        }
    }

    fun startRebind(follow: FollowRowModel) {
        val sites = ApiConfig.get().getSourceBeanList()
            .filter { it.isSearchable() }
            .map { RebindSite(it.key.orEmpty(), it.name.orEmpty()) }
            .filter { it.key.isNotEmpty() && it.name.isNotEmpty() }
            .sortedWith(compareBy({ it.key != follow.sourceKey }, { it.name }))
        if (sites.isEmpty()) return
        _rebind.value = RebindState(follow = follow, sites = sites)
    }

    fun dismissRebind() {
        rebindToken++
        rebindWaiter?.complete(emptyList())
        rebindWaiter = null
        rebindAttemptToken = null
        searchCaller.cancelSearch()
        _rebind.value = null
    }

    fun rebindBackToSites() {
        rebindToken++
        rebindWaiter?.complete(emptyList())
        rebindWaiter = null
        rebindAttemptToken = null
        searchCaller.cancelSearch()
        _rebind.value = _rebind.value?.copy(
            siteKey = null,
            siteName = null,
            searching = false,
            results = emptyList(),
            matchedKeyword = null,
            page = 0,
            hasMore = false,
            loadingMore = false,
        )
    }

    fun chooseRebindSite(site: RebindSite) {
        val state = _rebind.value ?: return
        beginRebindSearch(state.copy(siteKey = site.key, siteName = site.name))
    }

    /** 站点内换关键词重搜（搜索不到时用户自己精简片名）。 */
    fun searchRebind(keyword: String) {
        val state = _rebind.value ?: return
        if (state.siteKey == null) return
        val trimmed = keyword.trim()
        if (trimmed.isEmpty()) return
        beginRebindSearch(state.copy(keyword = trimmed))
    }

    private fun beginRebindSearch(state: RebindState) {
        val siteKey = state.siteKey ?: return
        val rawKeyword = state.keyword.trim().ifEmpty { state.follow.name?.trim().orEmpty() }
        if (rawKeyword.isEmpty()) return
        val token = (++rebindToken).toString()
        _rebind.value = state.copy(
            keyword = rawKeyword,
            searching = true,
            results = emptyList(),
            matchedKeyword = null,
            page = 0,
            hasMore = false,
            loadingMore = false,
        )
        viewModelScope.launch(Dispatchers.IO) {
            val hit = try {
                searchRebindWithFallback(siteKey, rawKeyword, token)
            } catch (e: CancellationException) {
                throw e
            } catch (th: Throwable) {
                AppLog.e("FollowingViewModel", th)
                null
            }
            val current = _rebind.value
            if (current == null || rebindToken.toString() != token) return@launch
            _rebind.value = current.copy(
                searching = false,
                results = hit?.second.orEmpty(),
                matchedKeyword = hit?.first,
                page = if (hit == null) 0 else 1,
                hasMore = hit != null && hit.second.isNotEmpty() && REBIND_MAX_PAGE > 1,
                loadingMore = false,
            )
        }
    }

    /** 当前关键词的结果翻到下一页；空回包即到底，不再显示入口。 */
    fun loadMoreRebind() {
        val state = _rebind.value ?: return
        val siteKey = state.siteKey ?: return
        val keyword = state.matchedKeyword?.trim()?.takeIf { it.isNotEmpty() }
            ?: state.keyword.trim()
        if (keyword.isEmpty()) return
        if (state.searching || state.loadingMore || !state.hasMore) return
        if (state.page >= REBIND_MAX_PAGE) return
        val token = rebindToken.toString()
        val nextPage = state.page + 1
        _rebind.value = state.copy(loadingMore = true)
        viewModelScope.launch(Dispatchers.IO) {
            val incoming = try {
                searchRebindPage(siteKey, keyword, token, nextPage)
            } catch (e: CancellationException) {
                throw e
            } catch (th: Throwable) {
                AppLog.e("FollowingViewModel", th)
                null
            }.orEmpty()
            val current = _rebind.value
            if (current == null || rebindToken.toString() != token) return@launch
            _rebind.value = current.copy(
                loadingMore = false,
                page = if (incoming.isEmpty()) current.page else nextPage,
                hasMore = incoming.isNotEmpty() && nextPage < REBIND_MAX_PAGE,
                results = if (incoming.isEmpty()) {
                    current.results
                } else {
                    (current.results + incoming).distinctBy { it.id ?: it.name.orEmpty() }
                },
            )
        }
    }

    private suspend fun searchRebindPage(
        siteKey: String,
        keyword: String,
        token: String,
        page: Int,
    ): List<Movie.Video>? {
        val attemptToken = "$token#p$page"
        val done = CompletableDeferred<List<Movie.Video>>()
        rebindAttemptToken = attemptToken
        rebindWaiter = done
        searchCaller.cancelSearch()
        searchCaller.getSearch(siteKey, keyword, attemptToken, page.toString())
        val videos = withTimeoutOrNull(REBIND_PAGE_TIMEOUT_MS) { done.await() }
        if (rebindWaiter === done) rebindWaiter = null
        return videos
    }

    /**
     * 站点可能按另一套命名收录同一部片（续作编号、更新集数、语种后缀都不一样），
     * 所以按「原名 → 续作变体 → 摘掉装饰词 → 再去季标记」逐条试，命中即停。
     * 单次尝试有独立超时，整体不超过 [REBIND_SEARCH_TIMEOUT_MS]，避免一个慢站点吃掉整轮。
     */
    private suspend fun searchRebindWithFallback(
        siteKey: String,
        keyword: String,
        token: String,
    ): Pair<String, List<Movie.Video>>? {
        val candidates = SearchKeywords.candidates(keyword).ifEmpty { listOf(keyword) }
        val deadline = System.currentTimeMillis() + REBIND_SEARCH_TIMEOUT_MS
        for ((index, candidate) in candidates.withIndex()) {
            if (rebindToken.toString() != token) return null
            val remain = deadline - System.currentTimeMillis()
            if (remain <= 0) break
            val attemptToken = "$token#$index"
            val done = CompletableDeferred<List<Movie.Video>>()
            rebindAttemptToken = attemptToken
            rebindWaiter = done
            // 上一条尝试可能还卡在超时里，先掐掉，避免同一 spider 实例上并发两个搜索。
            searchCaller.cancelSearch()
            searchCaller.getSearch(siteKey, candidate, attemptToken)
            val videos = withTimeoutOrNull(remain.coerceAtMost(REBIND_ATTEMPT_TIMEOUT_MS)) { done.await() }
            if (rebindWaiter === done) rebindWaiter = null
            // 回包为空或超时都换下一个关键词；有空结果说明站点这条路走不通，别死等。
            val hit = videos.orEmpty()
            if (hit.isEmpty()) continue
            if (rebindToken.toString() != token) return null
            return candidate to hit.sortedByDescending { it.name?.trim() == keyword }
        }
        return null
    }

    fun confirmRebind(video: Movie.Video) {
        val state = _rebind.value ?: return
        val siteKey = state.siteKey ?: return
        val followId = state.follow.id
        val info = VodInfo.fromVideo(video).copy(sourceKey = siteKey)
        dismissRebind()
        viewModelScope.launch(Dispatchers.IO) {
            follows.rebind(followId, siteKey, info)
        }
    }

    private fun onRebindSearchResult(data: AbsXml?) {
        val data = data ?: return
        val state = _rebind.value ?: return
        val expected = rebindAttemptToken ?: return
        if (data.searchToken != expected) return
        if (data.sourceKey != state.siteKey) return
        val waiter = rebindWaiter ?: return
        rebindWaiter = null
        waiter.complete(data.movie?.videoList.orEmpty())
    }

    override fun onCleared() {
        searchCaller.cancelSearch()
        super.onCleared()
    }

    private companion object {
        const val REBIND_SEARCH_TIMEOUT_MS = 45_000L
        const val REBIND_ATTEMPT_TIMEOUT_MS = 20_000L
        const val REBIND_PAGE_TIMEOUT_MS = 10_000L
        const val REBIND_MAX_PAGE = 3
        const val SITE_DETAIL_TIMEOUT_MS = 15_000L
        const val SITE_CHECK_INTERVAL_MS = 60L * 60 * 1000
        const val SITE_CHECK_GAP_MS = 400L
    }
}

/** Room 实体 → 共享展示模型（只在 Android 侧需要）。 */
internal fun VodFollow.toRowModel(): FollowRowModel = FollowRowModel(
    id = id,
    vodId = vodId,
    sourceKey = sourceKey,
    cid = cid,
    name = name,
    pic = pic,
    addedTime = addedTime,
    updateDays = updateDays,
    updateHour = updateHour,
    reminderEnabled = reminderEnabled,
    tmdbInfo = tmdbInfo,
)
