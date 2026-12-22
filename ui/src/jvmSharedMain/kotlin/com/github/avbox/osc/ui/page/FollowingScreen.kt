@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.github.avbox.osc.ui.page

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.pullToRefresh
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.bean.Movie
import com.github.avbox.osc.bean.SiteHealth
import com.github.avbox.osc.bean.TmdbPosterCache
import com.github.avbox.osc.data.EpisodeTotals
import com.github.avbox.osc.data.PlaybackProgress
import com.github.avbox.osc.ui.WindowSize
import com.github.avbox.osc.ui.uniqueLazyKeys
import com.github.avbox.osc.ui.components.AppTopBarScaffold
import com.github.avbox.osc.ui.components.AVBoxBottomSheet
import com.github.avbox.osc.ui.components.BackToTopEffect
import com.github.avbox.osc.ui.components.LoadState
import com.github.avbox.osc.ui.components.LoadStateBox
import com.github.avbox.osc.ui.components.ProvideTmdbPosterLookup
import com.github.avbox.osc.ui.components.SearchField
import com.github.avbox.osc.ui.components.SettingsCard
import com.github.avbox.osc.ui.components.SettingsCardPosition
import com.github.avbox.osc.ui.components.SettingsGroup
import com.github.avbox.osc.ui.components.SettingsOptionRow
import com.github.avbox.osc.ui.components.SiteHealthBadge
import com.github.avbox.osc.ui.components.VodPoster
import com.github.avbox.osc.ui.components.WeekdayChip
import com.github.avbox.osc.ui.components.WeekdayRes
import com.github.avbox.osc.ui.components.WithTmdbPosterLookup
import com.github.avbox.osc.ui.platform.PlatformBackHandler
import com.github.avbox.osc.ui.platform.PlatformLoadingIndicator
import com.github.avbox.ui.resources.*
import org.jetbrains.compose.resources.stringResource

@Composable
fun FollowingScreen(
    contentPadding: PaddingValues = PaddingValues(0.dp),
    items: List<FollowListEntry> = emptyList(),
    loading: Boolean = false,
    refreshing: Boolean = false,
    selectedDay: Int? = null,
    editMode: Boolean = false,
    selected: Set<Int> = emptySet(),
    episodeTotals: Map<String, Int> = emptyMap(),
    siteTotals: Map<String, Int> = emptyMap(),
    playedPercents: Map<String, Int> = emptyMap(),
    today: Int = 0,
    rebindState: RebindState? = null,
    siteHealth: Map<String, SiteHealth> = emptyMap(),
    posterCache: TmdbPosterCache? = null,
    actions: FollowingActions = FollowingActions(),
) {
    val navStart = contentPadding.calculateStartPadding(LocalLayoutDirection.current)
    val navBottom = contentPadding.calculateBottomPadding()
    val focusManager = LocalFocusManager.current

    val listState = rememberLazyGridState()
    BackToTopEffect(listState)
    val topBarExpanded = remember { mutableStateOf(true) }
    val atTop by remember {
        derivedStateOf { !listState.canScrollBackward && topBarExpanded.value }
    }
    val pullState = rememberPullToRefreshState()
    var deleteDialog by remember { mutableStateOf(false) }
    var clearDialog by remember { mutableStateOf(false) }
    // 追剧搜索：顶栏放大镜开关 + 搜索词；只过滤展示，不改追剧数据
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }

    // 半自动「已看」：手动标记之外，按历史与集数快照现算「已追平」，双端都在这一处合并。
    val resolved = remember(items, episodeTotals, siteTotals) {
        FollowListRules.withAutoWatched(items, episodeTotals, siteTotals)
    }
    val followIds = remember(resolved) { resolved.map { it.follow.id } }
    val visible = remember(resolved, selectedDay) { FollowListRules.visible(resolved, selectedDay) }
    val dayLabels = WeekdayRes.map { stringResource(it) }

    val keyword = searchQuery.trim()
    // 搜索跨全部更新日：只在选中的那天里搜，会让人以为片子丢了
    val searching = searchOpen && keyword.isNotEmpty()
    val matches = remember(resolved, keyword) {
        if (keyword.isEmpty()) {
            resolved
        } else {
            resolved.filter { (it.follow.name ?: "").contains(keyword, ignoreCase = true) }
        }
    }
    val shown = if (searching) matches else visible
    // 搜索结果不带「某一天」的上下文，已看格按整周口径展示
    val dayContext = if (searching) null else selectedDay

    PlatformBackHandler(enabled = editMode || searchOpen) {
        if (editMode) {
            actions.exitEdit()
        } else {
            searchOpen = false
            searchQuery = ""
        }
    }
    // 搜索态把选中项收窄到结果里；平时仍按整周列表收窄（跨天批量删除是既有用法）
    val pruneIds = if (searching) matches.map { it.follow.id } else followIds
    LaunchedEffect(pruneIds) { actions.pruneSelection(pruneIds.toSet()) }
    LaunchedEffect(selectedDay) { if (visible.isNotEmpty()) listState.scrollToItem(0) }
    // 搜索词一变就回到顶部：原地过滤会停在旧滚动位置
    LaunchedEffect(keyword) { if (keyword.isNotEmpty()) listState.animateScrollToItem(0) }

    AppTopBarScaffold(
        // 记录/追剧是长期停留的列表页，顶栏固定不折叠，滚动时用毛玻璃挡住下方内容
        collapseEnabled = false,
        frostedChrome = true,
        topBarStartInset = navStart,
        topBarExpandedState = topBarExpanded,
        titleContent = {
            Text(
                text = stringResource(Res.string.tab_following),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        },
        actions = {
            AnimatedContent(
                targetState = editMode,
                transitionSpec = {
                    (fadeIn(animationSpec = spring(stiffness = Spring.StiffnessMedium)) +
                        scaleIn(initialScale = 0.8f, animationSpec = spring(stiffness = Spring.StiffnessMedium)))
                        .togetherWith(fadeOut(animationSpec = spring(stiffness = Spring.StiffnessMedium)))
                },
                label = "followingTopAction",
            ) { managing ->
                ManageActionGroup {
                    if (managing) {
                        ManageActionIcon(
                            iconRes = Res.drawable.ic_check,
                            contentDescription = stringResource(Res.string.common_done),
                            onClick = { actions.exitEdit() },
                            glass = false,
                        )
                        ManageActionIcon(
                            iconRes = Res.drawable.ic_delete,
                            contentDescription = stringResource(Res.string.common_delete_selected),
                            enabled = selected.isNotEmpty(),
                            glass = false,
                            onClick = { deleteDialog = true },
                        )
                    } else if (resolved.isNotEmpty()) {
                        // 一屏半以内不用搜索；但搜索开着时按钮必须保留，否则收不回去
                        if (resolved.size >= SEARCH_MIN_ITEMS || searchOpen) {
                            ManageActionIcon(
                                iconRes = Res.drawable.ic_search,
                                contentDescription = stringResource(Res.string.common_search),
                                glass = false,
                                onClick = {
                                    if (searchOpen) {
                                        searchOpen = false
                                        searchQuery = ""
                                    } else {
                                        searchOpen = true
                                    }
                                },
                            )
                        }
                        ManageActionIcon(
                            iconRes = Res.drawable.ic_edit,
                            contentDescription = stringResource(Res.string.common_edit),
                            onClick = { actions.enterEdit(null) },
                            glass = false,
                        )
                        // 原版顶栏：非编辑态还提供「清空全部」
                        if (actions.clearAll != null) {
                            ManageActionIcon(
                                iconRes = Res.drawable.ic_delete,
                                contentDescription = stringResource(Res.string.following_clear),
                                glass = false,
                                onClick = { clearDialog = true },
                            )
                        }
                    }
                }
            }
        },
    ) { topPad, _ ->
        Box(modifier = Modifier.fillMaxSize()) {
            Column(modifier = Modifier.fillMaxSize()) {
            AnimatedVisibility(
                visible = searchOpen,
                enter = fadeIn(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) +
                    expandVertically(
                        expandFrom = Alignment.Top,
                        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                    ),
                exit = fadeOut(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) +
                    shrinkVertically(
                        shrinkTowards = Alignment.Top,
                        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                    ),
            ) {
                SearchField(
                    query = searchQuery,
                    onQueryChange = { searchQuery = it },
                    // 已是即时过滤，回车只负责收起键盘
                    onSearch = { focusManager.clearFocus() },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp + navStart, end = 16.dp, top = topPad + 8.dp, bottom = 4.dp),
                )
            }
            if (resolved.isNotEmpty()) {
                // 搜索是跨日期的，搜的时候收起星期条，免得选中的那天看着像筛选条件
                if (!searching) {
                    WeekdayFilterBar(
                        // 搜索框已经占了顶栏下的位置，星期条不再重复让位
                        topPad = if (searchOpen) 0.dp else topPad,
                        navStart = navStart,
                        items = resolved,
                        today = today,
                        selectedDay = selectedDay,
                        onSelectDay = { actions.selectDay(it) },
                    )
                }
                val currentDay = selectedDay
                Text(
                    text = when {
                        searching || currentDay == null ->
                            stringResource(Res.string.following_section_week, shown.size)

                        else ->
                            stringResource(Res.string.following_section_day, dayLabels[currentDay], shown.size)
                    },
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp + navStart, end = 16.dp, top = 12.dp, bottom = 4.dp),
                )
            }
            when {
                loading -> Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    PlatformLoadingIndicator(Modifier.size(64.dp))
                }

                resolved.isEmpty() -> LoadStateBox(
                    state = LoadState.Empty,
                    emptyText = stringResource(Res.string.following_empty),
                    errorText = "",
                    retryText = "",
                    emptyIconRes = Res.drawable.ic_tab_following,
                    modifier = Modifier.fillMaxSize(),
                )

                searching && shown.isEmpty() -> Column(
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = stringResource(Res.string.search_no_result, keyword),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                // 搜索态走上面的「暂无搜索结果」，这里只管「选中的那天没有要追更的剧」
                !searching && visible.isEmpty() -> Column(
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = stringResource(Res.string.following_day_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(onClick = { actions.selectDay(null) }) {
                        Text(stringResource(Res.string.following_view_week))
                    }
                }

                else -> BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                    val columns = WindowSize.rowColumns((maxWidth - 32.dp - navStart).value.toInt(), 3)
                    // 追更列表按 follow.id 当 key，重复 id 会让 Lazy 网格抛「Key was already used」
                    val itemKeys = remember(shown) { shown.uniqueLazyKeys { it.follow.id.toString() } }
                    WithTmdbPosterLookup(posterCache) {
                        LazyVerticalGrid(
                            state = listState,
                            columns = GridCells.Fixed(columns),
                            modifier = Modifier
                                .fillMaxSize()
                                .pullToRefresh(
                                    isRefreshing = refreshing,
                                    state = pullState,
                                    enabled = atTop,
                                    onRefresh = { actions.refreshFromPull() },
                                ),
                            contentPadding = PaddingValues(
                                start = 16.dp + navStart,
                                end = 16.dp,
                                top = 8.dp,
                                bottom = 8.dp + navBottom,
                            ),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            itemsIndexed(shown, key = { index, _ -> itemKeys[index] }) { _, entry ->
                                val follow = entry.follow
                                FollowRow(
                                    follow = follow,
                                    history = entry.history,
                                    totalEpisodes = episodeTotals[EpisodeTotals.key(follow.sourceKey, follow.vodId)],
                                    siteTotal = siteTotals[EpisodeTotals.key(follow.sourceKey, follow.vodId)],
                                    playedPercent = playedPercents[PlaybackProgress.key(follow.sourceKey, follow.vodId)],
                                    watched = FollowListRules.isWatched(entry, dayContext),
                                    editMode = editMode,
                                    selected = follow.id in selected,
                                    selectedDay = dayContext,
                                    today = today,
                                    modifier = Modifier.animateItem(
                                        fadeInSpec = spring(stiffness = Spring.StiffnessMediumLow),
                                        placementSpec = spring(stiffness = Spring.StiffnessMediumLow),
                                        fadeOutSpec = spring(stiffness = Spring.StiffnessMediumLow),
                                    ),
                                    onClick = {
                                        if (editMode) {
                                            actions.toggleSelected(follow.id)
                                        } else {
                                            actions.onOpenFollow(follow)
                                        }
                                    },
                                    onLongClick = {
                                        if (editMode) actions.toggleSelected(follow.id) else actions.enterEdit(follow.id)
                                    },
                                    onWatchedChange = { actions.setWatched(follow.id, it) },
                                    onRebind = { actions.startRebind(follow) },
                                    onReminderChange = { enabled ->
                                        actions.setReminder(follow.id, enabled)
                                        if (enabled) actions.onReminderEnabled(follow.id)
                                    },
                                )
                            }
                        }
                        // 顶栏固定后，刷新指示器必须落在列表区域顶部（周日筛选条与分组标题之下），
                        // 否则会贴到屏幕最上方被顶栏盖住，下拉刷新转圈看不见
                        HomePullRefreshIndicator(
                            state = pullState,
                            isRefreshing = refreshing,
                            topPadding = 0.dp,
                            modifier = Modifier.align(Alignment.TopCenter),
                        )
                    }
                }
            }
            }
        }
    }

    if (deleteDialog) {
        ConfirmDeleteDialog(
            title = stringResource(Res.string.common_delete_selected),
            text = stringResource(Res.string.following_delete_selected_message, selected.size),
            onConfirm = { actions.deleteSelected() },
            onDismiss = { deleteDialog = false },
        )
    }

    if (clearDialog) {
        ConfirmDeleteDialog(
            title = stringResource(Res.string.following_clear),
            text = stringResource(Res.string.following_clear_message),
            onConfirm = {
                clearDialog = false
                actions.clearAll?.invoke()
            },
            onDismiss = { clearDialog = false },
        )
    }

    rebindState?.let { state ->
        RebindSheet(
            state = state,
            siteHealth = siteHealth,
            onDismiss = { actions.dismissRebind() },
            onBack = { actions.rebindBackToSites() },
            onChooseSite = { actions.chooseRebindSite(it) },
            onSearchKeyword = { actions.searchRebind(it) },
            onLoadMore = { actions.loadMoreRebind() },
            onPick = { actions.confirmRebind(it) },
        )
    }
}

@Composable
private fun RebindSheet(
    state: RebindState,
    siteHealth: Map<String, SiteHealth>,
    onDismiss: () -> Unit,
    onBack: () -> Unit,
    onChooseSite: (RebindSite) -> Unit,
    onSearchKeyword: (String) -> Unit,
    onLoadMore: () -> Unit,
    onPick: (Movie.Video) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val keyword = query.trim()
    AVBoxBottomSheet(
        onDismissRequest = onDismiss,
        title = null,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        headerContent = {
            Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                Text(
                    text = stringResource(Res.string.following_rebind_title, state.follow.name.orEmpty()),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
                if (state.siteKey == null) {
                    SearchField(
                        query = query,
                        onQueryChange = { query = it },
                        onSearch = {},
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 12.dp),
                        hint = stringResource(Res.string.following_rebind_search_hint),
                    )
                }
            }
        },
    ) {
        Column(
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (state.siteKey == null) {
                val shown = remember(state.sites, keyword) {
                    if (keyword.isEmpty()) {
                        state.sites
                    } else {
                        state.sites.filter {
                            it.name.contains(keyword, ignoreCase = true) ||
                                it.key.contains(keyword, ignoreCase = true)
                        }
                    }
                }
                if (shown.isEmpty()) {
                    Text(
                        text = stringResource(Res.string.search_no_result, keyword),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 24.dp),
                    )
                } else {
                    SettingsGroup(title = null) {
                        shown.forEachIndexed { index, site ->
                            SettingsCard(
                                position = when {
                                    shown.size <= 1 -> SettingsCardPosition.SINGLE
                                    index == 0 -> SettingsCardPosition.FIRST
                                    index == shown.size - 1 -> SettingsCardPosition.LAST
                                    else -> SettingsCardPosition.MIDDLE
                                },
                                color = MaterialTheme.colorScheme.surfaceBright,
                            ) {
                                SettingsOptionRow(
                                    title = site.name,
                                    selected = site.key == state.follow.sourceKey,
                                    onClick = { onChooseSite(site) },
                                    trailing = {
                                        SiteHealthBadge(
                                            health = siteHealth[site.key],
                                            modifier = Modifier.padding(end = 8.dp),
                                        )
                                    },
                                )
                            }
                        }
                    }
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = state.siteName.orEmpty(),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onBack) {
                        Text(stringResource(Res.string.following_rebind_switch))
                    }
                }
                var keywordInput by remember(state.siteKey) { mutableStateOf(state.keyword) }
                SearchField(
                    query = keywordInput,
                    onQueryChange = { keywordInput = it },
                    onSearch = { onSearchKeyword(keywordInput) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp, bottom = 8.dp),
                    hint = stringResource(Res.string.following_rebind_keyword_hint),
                    trailing = {
                        Text(
                            text = stringResource(Res.string.following_rebind_search_action),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .clickable { onSearchKeyword(keywordInput) }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                        )
                    },
                )
                val matchedKeyword = state.matchedKeyword
                if (!state.searching && matchedKeyword != null && matchedKeyword != state.keyword) {
                    Text(
                        text = stringResource(Res.string.following_rebind_matched_keyword, matchedKeyword),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                }
                when {
                    state.searching -> Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        PlatformLoadingIndicator(Modifier.size(40.dp))
                    }

                    state.results.isEmpty() -> Text(
                        text = stringResource(Res.string.following_rebind_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 24.dp),
                    )

                    else -> state.results.forEach { video ->
                        Surface(
                            onClick = { onPick(video) },
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceBright,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                VodPoster(
                                    name = video.name,
                                    pic = video.pic,
                                    modifier = Modifier
                                        .size(width = 44.dp, height = 66.dp)
                                        .clip(RoundedCornerShape(8.dp)),
                                )
                                Spacer(Modifier.width(12.dp))
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text(
                                        text = video.name.orEmpty(),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    val meta = listOfNotNull(
                                        video.year.takeIf { it > 0 }?.toString(),
                                        video.note?.takeIf { it.isNotBlank() },
                                    ).joinToString(" · ")
                                    if (meta.isNotEmpty()) {
                                        Text(
                                            text = meta,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                if (state.hasMore || state.loadingMore) {
                    TextButton(
                        onClick = onLoadMore,
                        enabled = !state.loadingMore,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        if (state.loadingMore) {
                            PlatformLoadingIndicator(Modifier.size(18.dp))
                        } else {
                            Text(stringResource(Res.string.following_rebind_load_more))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WeekdayFilterBar(
    topPad: Dp,
    navStart: Dp,
    items: List<FollowListEntry>,
    today: Int,
    selectedDay: Int?,
    onSelectDay: (Int?) -> Unit,
) {
    val counts = remember(items) { FollowListRules.dayCounts(items) }
    val labels = WeekdayRes.map { stringResource(it) }
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp + navStart, end = 16.dp, top = topPad + 8.dp),
    ) {
        WeekdayChip(
            label = stringResource(Res.string.following_week),
            selected = selectedDay == null,
            onClick = { onSelectDay(null) },
            modifier = Modifier.weight(1f),
        )
        labels.forEachIndexed { index, label ->
            WeekdayChip(
                label = label,
                selected = selectedDay == index,
                badgeCount = counts[index] ?: 0,
                todayOutline = index == today,
                onClick = { onSelectDay(index) },
                modifier = Modifier.weight(1f),
            )
        }
    }
}
