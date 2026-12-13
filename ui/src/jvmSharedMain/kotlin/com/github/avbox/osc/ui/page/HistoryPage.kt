@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.github.avbox.osc.ui.page

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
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
) {
    val nowMsState = rememberMinuteTickState()
    var menuTarget by remember { mutableStateOf<VodInfo?>(null) }
    BackToTopEffect(listState)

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

        else -> AnimatedContent(
            targetState = HistoryContent(items, episodeTotals, playedPercents),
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
                    emptyText = stringResource(Res.string.history_empty),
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
