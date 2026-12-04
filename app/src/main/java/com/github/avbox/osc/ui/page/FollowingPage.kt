@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.github.avbox.osc.ui.page

import android.widget.Toast

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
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
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.ContainedLoadingIndicator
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.github.avbox.osc.R
import com.github.avbox.osc.bean.Movie
import com.github.avbox.osc.bean.SiteHealth
import com.github.avbox.osc.data.AppGraph
import com.github.avbox.osc.data.EpisodeTotals
import com.github.avbox.osc.data.PlaybackProgress
import com.github.avbox.osc.ui.WindowSize
import com.github.avbox.osc.ui.components.AppTopBarScaffold
import com.github.avbox.osc.ui.components.AVBoxBottomSheet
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
import com.github.avbox.osc.util.SubscribeList
import kotlinx.coroutines.launch
import com.github.avbox.ui.resources.*
import org.jetbrains.compose.resources.stringResource

@Composable
fun FollowingPage(
    contentPadding: PaddingValues = PaddingValues(0.dp),
) {
    val vm: FollowingViewModel = viewModel()
    val context = LocalContext.current
    val navStart = contentPadding.calculateStartPadding(LocalLayoutDirection.current)
    val navBottom = contentPadding.calculateBottomPadding()

    val items by vm.items.collectAsStateWithLifecycle()
    val loading by vm.loading.collectAsStateWithLifecycle()
    val refreshing by vm.refreshing.collectAsStateWithLifecycle()
    val selectedDay by vm.selectedDay.collectAsStateWithLifecycle()
    val editMode by vm.editMode.collectAsStateWithLifecycle()
    val selected by vm.selected.collectAsStateWithLifecycle()
    val episodeTotals by vm.episodeTotals.collectAsStateWithLifecycle()
    val siteTotals by vm.siteTotals.collectAsStateWithLifecycle()
    val playedPercents by vm.playedPercents.collectAsStateWithLifecycle()
    val today by vm.today.collectAsStateWithLifecycle()
    val rebindState by vm.rebind.collectAsStateWithLifecycle()
    val siteHealth by vm.siteHealth.collectAsStateWithLifecycle()

    val listState = rememberLazyGridState()
    val topBarExpanded = remember { mutableStateOf(true) }
    val atTop by remember {
        derivedStateOf { !listState.canScrollBackward && topBarExpanded.value }
    }
    val pullState = rememberPullToRefreshState()
    val scope = rememberCoroutineScope()
    var deleteDialog by remember { mutableStateOf(false) }

    val follows = remember(items) { items.map { it.follow } }
    val visible = remember(items, selectedDay) { FollowListRules.visible(items, selectedDay) }
    val dayLabels = WeekdayRes.map { stringResource(it) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.refresh() }
    BackHandler(enabled = editMode) { vm.exitEdit() }
    LaunchedEffect(follows) { vm.pruneSelection(follows.map { it.id }.toSet()) }
    LaunchedEffect(selectedDay) { if (visible.isNotEmpty()) listState.scrollToItem(0) }

    AppTopBarScaffold(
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
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (managing) {
                        ManageActionIcon(
                            iconRes = Res.drawable.ic_check,
                            contentDescription = stringResource(Res.string.common_done),
                            onClick = { vm.exitEdit() },
                        )
                        ManageActionIcon(
                            iconRes = Res.drawable.ic_delete,
                            contentDescription = stringResource(Res.string.common_delete_selected),
                            enabled = selected.isNotEmpty(),
                            onClick = { deleteDialog = true },
                        )
                    } else if (items.isNotEmpty()) {
                        ManageActionIcon(
                            iconRes = Res.drawable.ic_edit,
                            contentDescription = stringResource(Res.string.common_edit),
                            onClick = { vm.enterEdit() },
                        )
                    }
                }
            }
        },
    ) { topPad, _ ->
        Box(modifier = Modifier.fillMaxSize()) {
            Column(modifier = Modifier.fillMaxSize()) {
            if (items.isNotEmpty()) {
                WeekdayFilterBar(
                    topPad = topPad,
                    navStart = navStart,
                    items = items,
                    today = today,
                    selectedDay = selectedDay,
                    onSelectDay = { vm.selectDay(it) },
                )
                val currentDay = selectedDay
                Text(
                    text = if (currentDay == null) {
                        stringResource(Res.string.following_section_week, visible.size)
                    } else {
                        stringResource(Res.string.following_section_day, dayLabels[currentDay], visible.size)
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
                    ContainedLoadingIndicator(Modifier.size(64.dp))
                }

                items.isEmpty() -> LoadStateBox(
                    state = LoadState.Empty,
                    emptyText = stringResource(Res.string.following_empty),
                    errorText = "",
                    retryText = "",
                    emptyIconRes = Res.drawable.ic_tab_following,
                    modifier = Modifier.fillMaxSize(),
                )

                visible.isEmpty() -> Column(
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = stringResource(Res.string.following_day_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(onClick = { vm.selectDay(null) }) {
                        Text(stringResource(Res.string.following_view_week))
                    }
                }

                else -> BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                    val columns = WindowSize.rowColumns((maxWidth - 32.dp - navStart).value.toInt(), 3)
                    ProvideTmdbPosterLookup(vm) {
                        LazyVerticalGrid(
                            state = listState,
                            columns = GridCells.Fixed(columns),
                            modifier = Modifier
                                .fillMaxSize()
                                .pullToRefresh(
                                    isRefreshing = refreshing,
                                    state = pullState,
                                    enabled = atTop,
                                    onRefresh = { vm.refreshFromPull() },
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
                            items(visible, key = { it.follow.id }) { entry ->
                                val follow = entry.follow
                                FollowRow(
                                    follow = follow,
                                    history = entry.history,
                                    totalEpisodes = episodeTotals[EpisodeTotals.key(follow.sourceKey, follow.vodId)],
                                    siteTotal = siteTotals[EpisodeTotals.key(follow.sourceKey, follow.vodId)],
                                    playedPercent = playedPercents[PlaybackProgress.key(follow.sourceKey, follow.vodId)],
                                    watched = FollowListRules.isWatched(entry, selectedDay),
                                    editMode = editMode,
                                    selected = follow.id in selected,
                                    selectedDay = selectedDay,
                                    today = today,
                                    modifier = Modifier.animateItem(
                                        fadeInSpec = spring(stiffness = Spring.StiffnessMediumLow),
                                        placementSpec = spring(stiffness = Spring.StiffnessMediumLow),
                                        fadeOutSpec = spring(stiffness = Spring.StiffnessMediumLow),
                                    ),
                                    onClick = {
                                        if (editMode) {
                                            vm.toggleSelected(follow.id)
                                        } else {
                                            val cid = follow.cid.orEmpty()
                                            when {
                                                cid.isEmpty() || cid == AppGraph.followRepository.currentCid() ->
                                                    context.jumpToDetail(
                                                        follow.vodId, follow.sourceKey, follow.name, follow.pic,
                                                    )

                                                SubscribeList.vodUrls().contains(cid) ->
                                                    scope.launch {
                                                        reopenViaSubscription(
                                                            context = context,
                                                            cid = cid,
                                                            sourceKey = follow.sourceKey,
                                                            vodId = follow.vodId,
                                                            name = follow.name,
                                                            pic = follow.pic,
                                                        )
                                                    }

                                                else -> context.jumpToSearch(follow.name.orEmpty())
                                            }
                                        }
                                    },
                                    onLongClick = {
                                        if (editMode) vm.toggleSelected(follow.id) else vm.enterEdit(follow.id)
                                    },
                                    onWatchedChange = { vm.setWatched(follow.id, it) },
                                    onRebind = { vm.startRebind(follow) },
                                    onReminderChange = { enabled ->
                                        vm.setReminder(follow.id, enabled)
                                        if (enabled && !NotificationManagerCompat.from(context).areNotificationsEnabled()) {
                                            Toast.makeText(
                                                context,
                                                R.string.follow_reminder_permission_hint,
                                                Toast.LENGTH_LONG,
                                            ).show()
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }
            }
            HomePullRefreshIndicator(
                state = pullState,
                isRefreshing = refreshing,
                topPadding = 0.dp,
                modifier = Modifier.align(Alignment.TopCenter),
            )
        }
    }

    if (deleteDialog) {
        ConfirmDeleteDialog(
            title = stringResource(Res.string.common_delete_selected),
            text = stringResource(Res.string.following_delete_selected_message, selected.size),
            onConfirm = { vm.deleteSelected() },
            onDismiss = { deleteDialog = false },
        )
    }

    rebindState?.let { state ->
        RebindSheet(
            state = state,
            siteHealth = siteHealth,
            onDismiss = { vm.dismissRebind() },
            onBack = { vm.rebindBackToSites() },
            onChooseSite = { vm.chooseRebindSite(it) },
            onSearchKeyword = { vm.searchRebind(it) },
            onLoadMore = { vm.loadMoreRebind() },
            onPick = { vm.confirmRebind(it) },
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
                        ContainedLoadingIndicator(Modifier.size(40.dp))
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
                            ContainedLoadingIndicator(Modifier.size(18.dp))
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
    items: List<FollowEntry>,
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
