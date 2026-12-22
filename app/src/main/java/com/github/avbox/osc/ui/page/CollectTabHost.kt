package com.github.avbox.osc.ui.page

import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.github.avbox.osc.ui.settings.UiSettingsState
import com.github.avbox.osc.util.SubscribeList
import kotlinx.coroutines.launch

/**
 * Android 侧的收藏页壳：Room 的 `VodCollect` → `CollectRowModel`，
 * 并把「同/异订阅源的打开策略」留在平台侧。
 *
 * 视图在 `:ui` 的 `CollectTab(items, ...)`，与桌面端共用。
 */
@Composable
internal fun CollectTab(
    vm: CollectViewModel,
    listState: LazyGridState,
    editMode: Boolean,
    selected: Set<Int>,
    onToggleSelected: (Int) -> Unit,
    onRequestDelete: (CollectRowModel) -> Unit,
    navStart: Dp,
    navBottom: Dp,
    searchQuery: String = "",
    onSearchQueryChange: ((String) -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val rawItems by vm.items.collectAsStateWithLifecycle()
    val loading by vm.loading.collectAsStateWithLifecycle()
    val placementAnim by vm.placementAnim.collectAsStateWithLifecycle()
    val unavailableKeys by vm.unavailableKeys.collectAsStateWithLifecycle()
    val columns = UiSettingsState.config.collectColumns

    val byId = rawItems.associateBy { it.id }
    val rows = rawItems.map { item ->
        CollectRowModel(
            id = item.id,
            cid = item.cid,
            vodId = item.vodId,
            sourceKey = item.sourceKey,
            name = item.name,
            pic = item.pic,
        )
    }

    CollectTab(
        items = rows,
        loading = loading,
        placementAnim = placementAnim,
        unavailableKeys = unavailableKeys,
        columns = columns,
        listState = listState,
        editMode = editMode,
        selected = selected,
        onToggleSelected = onToggleSelected,
        onRequestDelete = onRequestDelete,
        onOpenItem = { row ->
            val item = byId[row.id] ?: return@CollectTab
            val cid = item.cid.orEmpty()
            when {
                cid.isEmpty() || vm.isCurrentSource(cid) ->
                    context.jumpToDetail(
                        item.vodId, item.sourceKey, item.name, item.pic, collect = true,
                    )

                SubscribeList.vodUrls().contains(cid) ->
                    scope.launch {
                        reopenViaSubscription(
                            context = context,
                            cid = cid,
                            sourceKey = item.sourceKey,
                            vodId = item.vodId,
                            name = item.name,
                            pic = item.pic,
                            collect = true,
                        )
                    }

                else -> context.jumpToSearch(item.name.orEmpty())
            }
        },
        navStart = navStart,
        navBottom = navBottom,
        searchQuery = searchQuery,
        onSearchQueryChange = onSearchQueryChange,
    )
}
