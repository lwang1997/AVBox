package com.github.avbox.osc.ui.page

import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.github.avbox.osc.bean.VodInfo

/**
 * Android 侧的历史记录页壳：把 `HistoryViewModel` 的 Flow 收成状态，
 * 再把导航动作接到 `Context.jumpToDetail` / `Context.jumpToSearch`。
 *
 * 视图本身在 `:ui` 的 `HistoryTab(items, ...)`，与桌面端共用同一份代码。
 */
@Composable
internal fun HistoryTab(
    vm: HistoryViewModel,
    listState: LazyGridState,
    editMode: Boolean,
    selected: Set<String>,
    onToggleSelected: (String) -> Unit,
    onRequestDelete: (VodInfo) -> Unit,
    navStart: Dp,
    navBottom: Dp,
    searchQuery: String = "",
    onSearchQueryChange: ((String) -> Unit)? = null,
) {
    val context = LocalContext.current
    val items by vm.items.collectAsStateWithLifecycle()
    val loading by vm.loading.collectAsStateWithLifecycle()
    val episodeTotals by vm.episodeTotals.collectAsStateWithLifecycle()
    val playedPercents by vm.playedPercents.collectAsStateWithLifecycle()
    val placementAnim by vm.placementAnim.collectAsStateWithLifecycle()
    val incognito by vm.incognito.collectAsStateWithLifecycle()

    HistoryTab(
        items = items,
        loading = loading,
        incognito = incognito,
        episodeTotals = episodeTotals,
        playedPercents = playedPercents,
        placementAnim = placementAnim,
        listState = listState,
        editMode = editMode,
        selected = selected,
        onToggleSelected = onToggleSelected,
        onRequestDelete = onRequestDelete,
        onOpenDetail = { item ->
            context.jumpToDetail(item.id, item.sourceKey, item.name, item.pic)
        },
        onSearchTitle = { title -> context.jumpToSearch(title) },
        navStart = navStart,
        navBottom = navBottom,
        searchQuery = searchQuery,
        onSearchQueryChange = onSearchQueryChange,
    )
}
