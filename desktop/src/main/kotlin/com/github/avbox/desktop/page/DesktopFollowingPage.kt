package com.github.avbox.desktop.page

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.PaddingValues
import com.github.avbox.desktop.data.DesktopConfigRepository
import com.github.avbox.desktop.data.DesktopGraph
import com.github.avbox.desktop.data.DesktopSiteHealth
import com.github.avbox.desktop.data.DesktopSourceClient
import com.github.avbox.osc.api.TmdbPoster
import com.github.avbox.osc.bean.FollowTmdbInfo
import com.github.avbox.osc.bean.Movie
import com.github.avbox.osc.bean.TmdbPosterCache
import com.github.avbox.osc.bean.VodInfo
import com.github.avbox.osc.data.EpisodeTotals
import com.github.avbox.osc.data.FollowDays
import com.github.avbox.osc.data.FollowSiteInfo
import com.github.avbox.osc.data.FollowWatched
import com.github.avbox.osc.data.PlaybackProgress
import com.github.avbox.osc.data.VodFollow
import com.github.avbox.osc.ui.page.FollowListEntry
import com.github.avbox.osc.ui.page.FollowRowModel
import com.github.avbox.osc.ui.page.FollowingActions
import com.github.avbox.osc.ui.page.FollowingScreen
import com.github.avbox.osc.ui.page.RebindSite
import com.github.avbox.osc.ui.page.RebindState
import com.github.avbox.osc.ui.platform.PlatformToast
import com.github.avbox.osc.util.HistoryHelper
import com.github.avbox.osc.util.SearchKeywords
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * 桌面端「追剧」页：与手机端共用 `:ui` 的 [FollowingScreen]。
 *
 * 数据层复用 `:core` 的 Room 仓储（[DesktopGraph]），映射方式与
 * Android 的 `FollowingViewModel` 一致：VodFollow → FollowRowModel，
 * 再拼上本地历史与本周已看标记。
 *
 * 暂缓能力（移动端独有）：TMDB 更新检查、换源重绑。
 * 更新提醒已由 DesktopFollowReminder 在启动时核对并弹托盘通知。
 */
@Composable
fun DesktopFollowingPage(
    repo: DesktopConfigRepository,
    client: DesktopSourceClient,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    /** 二级页面（详情）开关：进入后隐藏左侧 tab 栏。 */
    onSecondaryOpenChange: (Boolean) -> Unit = {},
    /** 详情页开关：与原版一致，详情内容从窗口顶部开始。 */
    onDetailOpenChange: (Boolean) -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    var detailTarget by remember { mutableStateOf<DetailTarget?>(null) }

    var entries by remember { mutableStateOf<List<FollowListEntry>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var refreshing by remember { mutableStateOf(false) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var selectedDay by remember { mutableStateOf<Int?>(null) }
    var editMode by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Set<Int>>(emptySet()) }

    val playedPercents by PlaybackProgress.percents.collectAsState()
    val siteHealth by DesktopSiteHealth.results.collectAsState()
    var episodeTotals by remember { mutableStateOf(EpisodeTotals.snapshot()) }
    var siteTotals by remember { mutableStateOf(FollowSiteInfo.totals()) }
    var rawFollows by remember { mutableStateOf<List<VodFollow>>(emptyList()) }
    var rebindState by remember { mutableStateOf<RebindState?>(null) }
    var rebindToken by remember { mutableIntStateOf(0) }
    /** 重绑搜索命中的总页数（站点 pagecount），0 表示未知，按空回包判定到底。 */
    var rebindPageCount by remember { mutableIntStateOf(0) }
    val incognito = remember { HistoryHelper.isIncognito() }

    /** 没有 TMDB 更新快照、或快照里集数为空的条目才需要回站点核对。 */
    fun needsSiteUpdate(follow: VodFollow): Boolean {
        if (follow.sourceKey.isNullOrBlank() || follow.vodId.isNullOrBlank()) return false
        val tmdb = FollowTmdbInfo.decode(follow.tmdbInfo)
        return tmdb == null || (tmdb.displayUpdateEpisode <= 0 && tmdb.totalEpisodes <= 0)
    }
    val today = FollowDays.todayIndex()

    val secondaryOpen = detailTarget != null
    LaunchedEffect(secondaryOpen) { onSecondaryOpenChange(secondaryOpen) }
    LaunchedEffect(detailTarget != null) { onDetailOpenChange(detailTarget != null) }
    DisposableEffect(Unit) {
        onDispose {
            onSecondaryOpenChange(false)
            onDetailOpenChange(false)
        }
    }

    LaunchedEffect(repo, refreshTick) {
        if (!repo.loaded) repo.load(useCache = true)
        // 首次进入才铺全屏 loading；下拉刷新保留列表，只转刷新指示器
        if (entries.isEmpty()) loading = true else refreshing = true
        combine(
            DesktopGraph.followRepository.observeAll(),
            FollowWatched.state,
            FollowWatched.skipState,
        ) { follows, watched, skip ->
            Triple(follows, watched, skip)
        }.collect { (follows, watched, skip) ->
            rawFollows = follows
            entries = follows.map { follow ->
                val owner = FollowWatched.ownerOf(follow.sourceKey, follow.vodId)
                FollowListEntry(
                    follow = follow.toRowModel(),
                    history = if (incognito) {
                        null
                    } else {
                        DesktopGraph.historyRepository.getVodInfo(
                            follow.sourceKey.orEmpty(),
                            follow.vodId.orEmpty(),
                        )
                    },
                    watchedDays = watched[owner].orEmpty(),
                    skipDays = skip[owner].orEmpty(),
                )
            }
            episodeTotals = EpisodeTotals.snapshot()
            siteTotals = FollowSiteInfo.totals()
            loading = false
            refreshing = false
        }
    }

    // 没有 TMDB 更新信息时，从绑定站点拉详情核对集数（对齐手机端 FollowingViewModel）。
    LaunchedEffect(rawFollows, refreshTick) {
        if (incognito || HistoryHelper.isIncognito()) return@LaunchedEffect
        for (follow in rawFollows) {
            if (!needsSiteUpdate(follow)) continue
            val sourceKey = follow.sourceKey ?: continue
            val vodId = follow.vodId ?: continue
            val owner = EpisodeTotals.key(sourceKey, vodId)
            if (System.currentTimeMillis() - FollowSiteInfo.checkedAt(owner) < SITE_CHECK_INTERVAL_MS) continue
            val source = repo.find(sourceKey) ?: continue
            val outcome = client.detail(source, vodId)
            if (outcome is DesktopSourceClient.Outcome.Ok) {
                val video = outcome.value ?: continue
                val vod = VodInfo.fromVideo(video)
                val total = vod.seriesMap.orEmpty().values
                    .mapNotNull { EpisodeTotals.episodeCount(it.map { series -> series.name }) }
                    .maxOrNull()
                if (total != null) {
                    FollowSiteInfo.putTotal(owner, total)
                    EpisodeTotals.put(sourceKey, vodId, total)
                }
                episodeTotals = EpisodeTotals.snapshot()
                siteTotals = FollowSiteInfo.totals()
            }
            FollowSiteInfo.markChecked(owner, System.currentTimeMillis())
            delay(SITE_CHECK_GAP_MS)
        }
    }

    val detail = detailTarget
    if (detail != null) {
        DesktopDetailPage(
            client = client,
            source = detail.source,
            videoId = detail.videoId,
            fallbackTitle = detail.title,
            fallbackPic = detail.pic,
            contentPadding = contentPadding,
            onBack = { detailTarget = null },
            onPlay = { url, label, episodes, index, playFlag, vodInfo, music ->
                DesktopPlayerLauncher.open(
                    PlayerLaunch(
                        url = url,
                        title = label,
                        episodes = episodes,
                        index = index,
                        client = client,
                        source = detail.source,
                        playFlag = playFlag,
                        vodInfo = vodInfo,
                        music = music,
                    ),
                )
            },
        )
        return
    }

    fun openFollow(follow: FollowRowModel) {
        val source = if (follow.sourceKey.isNullOrEmpty()) {
            repo.homeSource()
        } else {
            repo.find(follow.sourceKey)
        }
        val vodId = follow.vodId
        if (source == null || vodId.isNullOrEmpty()) {
            PlatformToast.show("站点不可用：" + (follow.name ?: follow.sourceKey.orEmpty()))
            return
        }
        detailTarget = DetailTarget(source, vodId, follow.name.orEmpty(), follow.pic)
    }

    fun setWatched(id: Int, watched: Boolean) {
        val entry = entries.firstOrNull { it.follow.id == id } ?: return
        val days = selectedDay?.let { setOf(it) } ?: FollowDays.decode(entry.follow.updateDays)
        if (days.isEmpty()) return
        val owner = FollowWatched.ownerOf(entry.follow.sourceKey, entry.follow.vodId)
        val week = FollowWatched.weekStart()
        if (watched) {
            FollowWatched.mark(owner, days, week)
            FollowWatched.clearSkip(owner, days, week)
        } else {
            FollowWatched.clear(owner, days, week)
            FollowWatched.markSkip(owner, days, week)
        }
    }

    fun beginRebindSearch(siteKey: String, siteName: String, keyword: String) {
        val state = rebindState ?: return
        val rawKeyword = keyword.trim().ifEmpty { state.follow.name?.trim().orEmpty() }
        if (rawKeyword.isEmpty()) return
        val token = ++rebindToken
        rebindPageCount = 0
        rebindState = state.copy(
            siteKey = siteKey,
            siteName = siteName,
            keyword = rawKeyword,
            searching = true,
            results = emptyList(),
            matchedKeyword = null,
            page = 0,
            hasMore = false,
            loadingMore = false,
        )
        scope.launch {
            val source = repo.find(siteKey)
            var hitKeyword: String? = null
            var hit: List<Movie.Video> = emptyList()
            if (source != null) {
                val candidates = SearchKeywords.candidates(rawKeyword).ifEmpty { listOf(rawKeyword) }
                for (candidate in candidates) {
                    val outcome = client.search(source, candidate)
                    val xml = (outcome as? DesktopSourceClient.Outcome.Ok)?.value
                    val list = xml?.movie?.videoList.orEmpty()
                    if (list.isNotEmpty()) {
                        hitKeyword = candidate
                        hit = list.sortedByDescending { it.name?.trim() == state.follow.name?.trim() }
                        rebindPageCount = xml?.movie?.pagecount ?: 0
                        break
                    }
                }
            }
            val current = rebindState
            if (current == null || rebindToken != token) return@launch
            rebindState = current.copy(
                searching = false,
                results = hit,
                matchedKeyword = hitKeyword,
                page = if (hit.isEmpty()) 0 else 1,
                hasMore = hit.isNotEmpty() && rebindHasMore(1, rebindPageCount),
                loadingMore = false,
            )
        }
    }

    /** 重绑搜索结果翻页：空回包即到底，与手机端 `FollowingViewModel.loadMoreRebind` 一致。 */
    fun loadMoreRebind() {
        val state = rebindState ?: return
        val siteKey = state.siteKey ?: return
        val keyword = state.matchedKeyword?.trim()?.takeIf { it.isNotEmpty() }
            ?: state.keyword.trim()
        if (keyword.isEmpty() || state.searching || state.loadingMore || !state.hasMore) return
        val nextPage = state.page + 1
        if (!rebindHasMore(state.page, rebindPageCount)) return
        val token = rebindToken
        rebindState = state.copy(loadingMore = true)
        scope.launch {
            val source = repo.find(siteKey)
            val incoming = if (source != null) {
                val outcome = client.search(source, keyword, nextPage)
                val xml = (outcome as? DesktopSourceClient.Outcome.Ok)?.value
                xml?.movie?.pagecount?.let { if (it > 0) rebindPageCount = it }
                xml?.movie?.videoList.orEmpty()
            } else emptyList()
            val current = rebindState
            if (current == null || rebindToken != token) return@launch
            rebindState = current.copy(
                loadingMore = false,
                page = if (incoming.isEmpty()) current.page else nextPage,
                hasMore = incoming.isNotEmpty() && rebindHasMore(nextPage, rebindPageCount),
                results = if (incoming.isEmpty()) {
                    current.results
                } else {
                    (current.results + incoming).distinctBy { it.id ?: it.name.orEmpty() }
                },
            )
        }
    }

    val posterCache = remember {
        object : TmdbPosterCache {
            override fun tmdbCachedPoster(name: String?, year: Int, altName: String?): String? =
                TmdbPoster.cachedPoster(name, year, altName)
        }
    }

    FollowingScreen(
        contentPadding = contentPadding,
        items = entries,
        loading = loading,
        refreshing = refreshing,
        selectedDay = selectedDay,
        editMode = editMode,
        selected = selected,
        episodeTotals = episodeTotals,
        siteTotals = siteTotals,
        playedPercents = if (incognito) emptyMap() else playedPercents,
        today = today,
        rebindState = rebindState,
        siteHealth = siteHealth,
        posterCache = posterCache,
        actions = FollowingActions(
            refresh = { refreshTick++ },
            enterEdit = { day ->
                selectedDay = day
                editMode = true
                selected = emptySet()
            },
            exitEdit = {
                editMode = false
                selected = emptySet()
            },
            selectDay = { day -> selectedDay = day },
            refreshFromPull = { refreshTick++ },
            toggleSelected = { id ->
                selected = if (id in selected) selected - id else selected + id
            },
            pruneSelection = { ids ->
                val pruned = selected.intersect(ids)
                if (pruned.size != selected.size) selected = pruned
                if (ids.isEmpty()) editMode = false
            },
            setWatched = ::setWatched,
            setReminder = { id, enabled ->
                scope.launch { DesktopGraph.followRepository.setReminderEnabled(id, enabled) }
            },
            onReminderEnabled = { /* 开关落库，启动检查时由 DesktopFollowReminder 读取 */ },
            deleteSelected = {
                val ids = selected.toList()
                editMode = false
                selected = emptySet()
                scope.launch { DesktopGraph.followRepository.deleteSelected(ids) }
            },
            clearAll = {
                editMode = false
                selected = emptySet()
                scope.launch {
                    DesktopGraph.followRepository.deleteSelected(entries.map { it.follow.id })
                }
            },
            startRebind = { follow ->
                val sites = repo.searchableSites()
                    .map { RebindSite(it.key.orEmpty(), it.name.orEmpty()) }
                    .filter { it.key.isNotEmpty() && it.name.isNotEmpty() }
                    .sortedWith(compareBy({ it.key != follow.sourceKey }, { it.name }))
                if (sites.isNotEmpty()) rebindState = RebindState(follow = follow, sites = sites)
            },
            dismissRebind = {
                rebindToken++
                rebindState = null
            },
            rebindBackToSites = {
                rebindState = rebindState?.copy(
                    siteKey = null,
                    siteName = null,
                    searching = false,
                    results = emptyList(),
                    matchedKeyword = null,
                    page = 0,
                    hasMore = false,
                    loadingMore = false,
                )
            },
            chooseRebindSite = { site -> beginRebindSearch(site.key, site.name, "") },
            searchRebind = { keyword ->
                val state = rebindState
                val siteKey = state?.siteKey
                if (state != null && siteKey != null) {
                    beginRebindSearch(siteKey, state.siteName.orEmpty(), keyword)
                }
            },
            loadMoreRebind = ::loadMoreRebind,
            confirmRebind = { video ->
                val state = rebindState
                val siteKey = state?.siteKey
                if (state != null && siteKey != null) {
                    val info = VodInfo.fromVideo(video).copy(sourceKey = siteKey)
                    rebindToken++
                    rebindState = null
                    scope.launch {
                        DesktopGraph.followRepository.rebind(state.follow.id, siteKey, info)
                    }
                }
            },
            onOpenFollow = ::openFollow,
        ),
    )
}

/** Room 实体 → 共享展示模型（与 Android 侧同名映射保持一致）。 */
private fun VodFollow.toRowModel(): FollowRowModel = FollowRowModel(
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

/** 同一条追剧两次回站点核对集数的最小间隔。 */
private const val SITE_CHECK_INTERVAL_MS = 60L * 60 * 1000

/** 逐条核对时的请求间隔，避免同时打满站点。 */
private const val SITE_CHECK_GAP_MS = 400L

/** 重绑搜索最多翻到第 3 页，与手机端 `FollowingViewModel.REBIND_MAX_PAGE` 一致。 */
private const val REBIND_MAX_PAGE = 3

/** 与手机端 `REBIND_MAX_PAGE` 同口径：最多翻到第 3 页；站点给出 pagecount 时按它收口。 */
private fun rebindHasMore(currentPage: Int, pageCount: Int): Boolean {
    if (currentPage >= REBIND_MAX_PAGE) return false
    return if (pageCount > 0) currentPage < pageCount else true
}
