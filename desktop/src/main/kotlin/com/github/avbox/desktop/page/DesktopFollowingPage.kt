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
import com.github.avbox.desktop.data.DesktopSourceClient
import com.github.avbox.osc.data.FollowDays
import com.github.avbox.osc.data.FollowWatched
import com.github.avbox.osc.data.PlaybackProgress
import com.github.avbox.osc.data.VodFollow
import com.github.avbox.osc.ui.page.FollowListEntry
import com.github.avbox.osc.ui.page.FollowRowModel
import com.github.avbox.osc.ui.page.FollowingActions
import com.github.avbox.osc.ui.page.FollowingScreen
import com.github.avbox.osc.ui.platform.PlatformToast
import com.github.avbox.osc.util.HistoryHelper
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * 桌面端「追剧」页：与手机端共用 `:ui` 的 [FollowingScreen]。
 *
 * 数据层复用 `:core` 的 Room 仓储（[DesktopGraph]），映射方式与
 * Android 的 `FollowingViewModel` 一致：VodFollow → FollowRowModel，
 * 再拼上本地历史与本周已看标记。
 *
 * 暂缓能力（移动端独有）：TMDB 更新检查、换源重绑、系统通知提醒。
 */
@Composable
fun DesktopFollowingPage(
    repo: DesktopConfigRepository,
    client: DesktopSourceClient,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    /** 播放页开关：供 MainShell 收起底部导航（否则导航浮层会压住播放控制条）。 */
    onPlayerOpenChange: (Boolean) -> Unit = {},
    /** 二级页面（详情）开关：进入后隐藏左侧 tab 栏。 */
    onSecondaryOpenChange: (Boolean) -> Unit = {},
    /** 详情页开关：与原版一致，详情内容从窗口顶部开始。 */
    onDetailOpenChange: (Boolean) -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    var detailTarget by remember { mutableStateOf<DetailTarget?>(null) }
    var playerTarget by remember { mutableStateOf<PlayerLaunch?>(null) }

    var entries by remember { mutableStateOf<List<FollowListEntry>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var refreshing by remember { mutableStateOf(false) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var selectedDay by remember { mutableStateOf<Int?>(null) }
    var editMode by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Set<Int>>(emptySet()) }

    val playedPercents by PlaybackProgress.percents.collectAsState()
    val incognito = remember { HistoryHelper.isIncognito() }
    val today = FollowDays.todayIndex()

    LaunchedEffect(playerTarget != null) { onPlayerOpenChange(playerTarget != null) }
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
        ) { follows, watched -> follows to watched }.collect { (follows, watched) ->
            entries = follows.map { follow ->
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
                    watchedDays = watched[
                        FollowWatched.ownerOf(follow.sourceKey, follow.vodId)
                    ].orEmpty(),
                )
            }
            loading = false
            refreshing = false
        }
    }

    val player = playerTarget
    if (player != null) {
        DesktopPlayerPage(
            client = player.client,
            source = player.source,
            playFlag = player.playFlag,
            url = player.url,
            title = player.title,
            episodes = player.episodes,
            initialIndex = player.index,
            onClose = { playerTarget = null },
        )
        return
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
            onPlay = { url, label, episodes, index, playFlag ->
                playerTarget = PlayerLaunch(url, label, episodes, index, client, detail.source, playFlag)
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
        } else {
            FollowWatched.clear(owner, days, week)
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
        episodeTotals = emptyMap(),
        siteTotals = emptyMap(),
        playedPercents = if (incognito) emptyMap() else playedPercents,
        today = today,
        rebindState = null,
        siteHealth = emptyMap(),
        posterCache = null,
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
            onReminderEnabled = { /* 桌面没有系统通知，开关只落库 */ },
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
