@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.github.avbox.osc.ui.page

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.bean.VodInfo
import com.github.avbox.osc.data.EpisodeTotals
import com.github.avbox.osc.data.PlaybackProgress
import com.github.avbox.osc.ui.WindowSize
import com.github.avbox.osc.ui.uniqueLazyKeys
import com.github.avbox.osc.ui.components.AVBoxOptionSheet
import com.github.avbox.osc.ui.components.BackToTopEffect
import com.github.avbox.osc.ui.components.LoadState
import com.github.avbox.osc.ui.components.LoadStateBox
import com.github.avbox.osc.ui.components.SearchField
import com.github.avbox.osc.ui.platform.PlatformLoadingIndicator
import com.github.avbox.ui.resources.*
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource

private data class HistoryContent(
    val items: List<VodInfo>,
    val episodeTotals: Map<String, Int>,
    val playedPercents: Map<String, Int>,
)

/**
 * 历史记录页（无状态，照上游 `HistoryTab` 的形状）。
 *
 * 数据与导航都由调用方给：Android 侧是 `HistoryViewModel` + `Context.jumpToDetail`，
 * 桌面侧是 `DesktopLibraryController` + `DesktopNavigator`。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HistoryTab(
    items: List<VodInfo>,
    loading: Boolean,
    incognito: Boolean,
    episodeTotals: Map<String, Int>,
    playedPercents: Map<String, Int>,
    placementAnim: Boolean,
    listState: LazyGridState,
    editMode: Boolean,
    selected: Set<String>,
    onToggleSelected: (String) -> Unit,
    onRequestDelete: (VodInfo) -> Unit,
    onOpenDetail: (VodInfo) -> Unit,
    onSearchTitle: (String) -> Unit,
    navStart: Dp,
    navBottom: Dp,
    /** 搜索词；配合 [onSearchQueryChange] 使用，只影响展示，不改动原始记录。 */
    searchQuery: String = "",
    /** 非 null 时在列表上方渲染搜索框（如手机端记录页顶栏的搜索按钮）；null 表示本端不提供搜索。 */
    onSearchQueryChange: ((String) -> Unit)? = null,
) {
    val nowMsState = rememberMinuteTickState()
    var menuTarget by remember { mutableStateOf<VodInfo?>(null) }
    BackToTopEffect(listState)

    val query = searchQuery.trim()
    val focusManager = LocalFocusManager.current
    val shownItems = if (onSearchQueryChange != null && query.isNotEmpty()) {
        remember(items, query) { filterHistoryItems(items, query) }
    } else {
        items
    }
    // 真的一条记录都没有时仍显示「暂无观看历史」，只有搜不到才提示搜索无结果
    val noSearchResult = query.isNotEmpty() && items.isNotEmpty() && shownItems.isEmpty()

    // 搜索词一变就回到顶部：原地过滤会停在旧滚动位置，结果容易悬在半空
    LaunchedEffect(query) {
        if (query.isNotEmpty()) listState.animateScrollToItem(0)
    }

    when {
        incognito -> LoadStateBox(
            state = LoadState.Empty,
            emptyText = stringResource(Res.string.history_incognito),
            errorText = "",
            retryText = "",
            emptyIconRes = Res.drawable.ic_empty_record,
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = navBottom),
        )

        loading -> Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = navBottom),
            contentAlignment = Alignment.Center,
        ) {
            PlatformLoadingIndicator(Modifier.size(64.dp))
        }

        else -> Column(modifier = Modifier.fillMaxSize()) {
            AnimatedVisibility(
                visible = onSearchQueryChange != null,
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
                    onQueryChange = { onSearchQueryChange?.invoke(it) },
                    // 已是即时过滤，回车只负责收起键盘
                    onSearch = { focusManager.clearFocus() },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp + navStart, end = 16.dp, top = 4.dp, bottom = 4.dp),
                )
            }
            AnimatedContent(
                modifier = Modifier.weight(1f),
                targetState = HistoryContent(shownItems, episodeTotals, playedPercents),
                contentKey = { it.items.isEmpty() },
                transitionSpec = {
                    fadeIn(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) togetherWith
                        fadeOut(animationSpec = spring(stiffness = Spring.StiffnessMediumLow))
                },
                label = "historyContent",
            ) { content ->
                if (content.items.isEmpty()) {
                    LoadStateBox(
                        state = LoadState.Empty,
                        emptyText = if (noSearchResult) {
                            stringResource(Res.string.search_no_result, query)
                        } else {
                            stringResource(Res.string.history_empty)
                        },
                        errorText = "",
                        retryText = "",
                        emptyIconRes = Res.drawable.ic_empty_record,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(bottom = navBottom),
                    )
                } else {
                    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                        val columns = WindowSize.rowColumns((maxWidth - 32.dp - navStart).value.toInt(), 3)
                        // 同源同 id 的两条记录（不同集/不同线路）会撞 key，Lazy 网格遇到重复 key 直接抛异常
                        val itemKeys = remember(content.items) { content.items.uniqueLazyKeys { vodKey(it) } }
                        LazyVerticalGrid(
                            state = listState,
                            columns = GridCells.Fixed(columns),
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(
                                start = 16.dp + navStart,
                                end = 16.dp,
                                top = 12.dp,
                                bottom = 8.dp + navBottom,
                            ),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            itemsIndexed(content.items, key = { index, _ -> itemKeys[index] }) { _, item ->
                                val itemKey = vodKey(item)
                                HistoryRow(
                                    item = item,
                                    totalEpisodes = content.episodeTotals[
                                        EpisodeTotals.key(item.sourceKey, item.id),
                                    ],
                                    playedPercent = content.playedPercents[
                                        PlaybackProgress.key(item.sourceKey, item.id),
                                    ],
                                    nowMs = nowMsState,
                                    editMode = editMode,
                                    selected = itemKey in selected,
                                    modifier = Modifier.animateItem(
                                        fadeInSpec = spring(stiffness = Spring.StiffnessMediumLow),
                                        placementSpec = if (placementAnim) {
                                            spring(stiffness = Spring.StiffnessMediumLow)
                                        } else {
                                            null
                                        },
                                        fadeOutSpec = spring(stiffness = Spring.StiffnessMediumLow),
                                    ),
                                    onClick = {
                                        if (editMode) onToggleSelected(itemKey) else onOpenDetail(item)
                                    },
                                    onLongClick = {
                                        if (editMode) onToggleSelected(itemKey) else menuTarget = item
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    menuTarget?.let { target ->
        val searchOtherSites = stringResource(Res.string.history_search_other_sites)
        val deleteRecord = stringResource(Res.string.history_delete_title)
        AVBoxOptionSheet(
            onDismissRequest = { menuTarget = null },
            title = target.name,
            options = listOf(searchOtherSites, deleteRecord),
            selected = null,
            onSelect = { option ->
                when (option) {
                    searchOtherSites -> onSearchTitle(target.name.orEmpty())
                    deleteRecord -> {
                        menuTarget = null
                        onRequestDelete(target)
                    }
                }
            },
        )
    }
}

/** 历史/收藏/追剧共用的唯一键；等价于 `sourceKey + "|" + id`。 */
fun vodKey(item: VodInfo): String = EpisodeTotals.key(item.sourceKey, item.id)

/**
 * 播放记录搜索：按片名 / 英文名 / 演员模糊匹配（忽略大小写），空词返回原列表。
 * 只做展示层过滤，不改动原始记录，删除、进度等逻辑仍按原列表的 key 走。
 */
fun filterHistoryItems(items: List<VodInfo>, query: String): List<VodInfo> {
    val keyword = query.trim()
    if (keyword.isEmpty()) return items
    return items.filter { item ->
        listOfNotNull(item.name, item.en, item.actor).any { it.contains(keyword, ignoreCase = true) }
    }
}

@Composable
private fun rememberMinuteTickState(): State<Long> {
    val nowMs = remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(MINUTE_MS - System.currentTimeMillis() % MINUTE_MS)
            nowMs.value = System.currentTimeMillis()
        }
    }
    return nowMs
}

private const val MINUTE_MS = 60_000L
