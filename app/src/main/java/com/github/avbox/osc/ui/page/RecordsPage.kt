package com.github.avbox.osc.ui.page

import com.github.avbox.osc.api.AppBootstrap
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.github.avbox.osc.R
import com.github.avbox.osc.bean.VodInfo
import com.github.avbox.osc.ui.components.AppTopBarScaffold
import com.github.avbox.osc.ui.components.CapsuleSegmentedButton
import com.github.avbox.osc.ui.components.ProvideTmdbPosterLookup
import com.github.avbox.osc.ui.components.SegmentOption
import com.github.avbox.osc.ui.download.DownloadTab
import kotlinx.coroutines.flow.drop
import com.github.avbox.ui.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private enum class RecordsMode {
    History,
    Collect,
    Download,
}

private sealed interface RecordsDialog {
    data object ClearHistory : RecordsDialog
    data object ClearCollect : RecordsDialog
    data object DeleteSelectedHistory : RecordsDialog
    data object DeleteSelectedCollect : RecordsDialog
    data class DeleteHistoryItem(val item: VodInfo) : RecordsDialog
    data class DeleteCollectItem(val id: Int, val name: String) : RecordsDialog
}

@Composable
fun RecordsPage(
    contentPadding: PaddingValues = PaddingValues(0.dp),
) {
    val historyVm: HistoryViewModel = viewModel()
    val collectVm: CollectViewModel = viewModel()

    val navStart = contentPadding.calculateStartPadding(LocalLayoutDirection.current)
    val navBottom = contentPadding.calculateBottomPadding()

    val historyItems by historyVm.items.collectAsStateWithLifecycle()
    val historyIncognito by historyVm.incognito.collectAsStateWithLifecycle()
    val collectItems by collectVm.items.collectAsStateWithLifecycle()

    var mode by rememberSaveable { mutableStateOf(RecordsMode.History) }
    val historyEdit by historyVm.editMode.collectAsStateWithLifecycle()
    val historySelected by historyVm.selected.collectAsStateWithLifecycle()
    val collectEdit by collectVm.editMode.collectAsStateWithLifecycle()
    val collectSelected by collectVm.selected.collectAsStateWithLifecycle()
    var dialog by remember { mutableStateOf<RecordsDialog?>(null) }

    val historyListState = rememberLazyGridState()
    val collectListState = rememberLazyGridState()

    val isHistory = mode == RecordsMode.History
    val isCollect = mode == RecordsMode.Collect
    val editing = when {
        isHistory -> historyEdit
        isCollect -> collectEdit
        else -> false
    }
    val canEdit = when {
        isHistory -> !historyIncognito && historyItems.isNotEmpty()
        isCollect -> collectItems.isNotEmpty()
        else -> false
    }
    val selectedCount = when {
        isHistory -> historySelected.size
        isCollect -> collectSelected.size
        else -> 0
    }
    // 播放记录 / 收藏搜索：顶栏放大镜开关 + 搜索词；只过滤展示，不改原始数据
    var historySearch by rememberSaveable { mutableStateOf(false) }
    var historyQuery by rememberSaveable { mutableStateOf("") }
    var collectSearch by rememberSaveable { mutableStateOf(false) }
    var collectQuery by rememberSaveable { mutableStateOf("") }

    // 一屏半以内不用搜索；但搜索开着时按钮必须保留，否则收不回去
    val searchReady = when {
        isHistory -> historyItems.size >= SEARCH_MIN_ITEMS || historySearch
        isCollect -> collectItems.size >= SEARCH_MIN_ITEMS || collectSearch
        else -> false
    }

    fun exitEdit() {
        historyVm.exitEdit()
        collectVm.exitEdit()
    }

    fun toggleSearch() {
        if (isHistory) {
            if (historySearch) {
                historySearch = false
                historyQuery = ""
            } else {
                exitEdit()
                historySearch = true
            }
        } else if (isCollect) {
            if (collectSearch) {
                collectSearch = false
                collectQuery = ""
            } else {
                exitEdit()
                collectSearch = true
            }
        }
    }

    BackHandler(enabled = editing || historySearch || collectSearch) {
        if (editing) {
            exitEdit()
        } else if (historySearch) {
            historySearch = false
            historyQuery = ""
        } else {
            collectSearch = false
            collectQuery = ""
        }
    }

    LaunchedEffect(mode) {
        exitEdit()
        dialog = null
        historySearch = false
        historyQuery = ""
        collectSearch = false
        collectQuery = ""
    }

    // 搜索时选中项要跟着可见列表收窄，避免搜走的记录仍被批量删除
    val visibleHistory = remember(historyItems, historyQuery) {
        filterHistoryItems(historyItems, historyQuery)
    }
    val visibleCollect = remember(collectItems, collectQuery) {
        filterByName(collectItems, collectQuery) { it.name }
    }

    LaunchedEffect(visibleHistory) {
        historyVm.pruneSelection(visibleHistory.map { HistoryViewModel.key(it) }.toSet())
    }

    LaunchedEffect(visibleCollect) {
        collectVm.pruneSelection(visibleCollect.map { it.id }.toSet())
    }

    var historyScrollPending by remember { mutableStateOf(false) }

    LaunchedEffect(historyVm) {
        historyVm.scrollSignal.drop(1).collect { historyScrollPending = true }
    }
    LaunchedEffect(mode, historyScrollPending) {
        if (mode == RecordsMode.History && historyScrollPending) {
            historyScrollPending = false
            if (historyVm.items.value.isNotEmpty()) historyListState.animateScrollToItem(0)
        }
    }

    LaunchedEffect(Unit) {
        AppBootstrap.state.collect { boot ->
            if (boot is AppBootstrap.Boot.Ready) historyVm.resolveSourceNames()
        }
    }

    AppTopBarScaffold(
        // 记录页顶栏固定不折叠，滚动时用毛玻璃挡住下方内容
        collapseEnabled = false,
        frostedChrome = true,
        topBarStartInset = navStart,
        titleContent = {
            Text(
                text = stringResource(Res.string.tab_records),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        },
        actions = {
            if (mode != RecordsMode.Download) {
                AnimatedContent(
                    targetState = editing && canEdit,
                    transitionSpec = {
                        (fadeIn(animationSpec = spring(stiffness = Spring.StiffnessMedium)) +
                            scaleIn(initialScale = 0.8f, animationSpec = spring(stiffness = Spring.StiffnessMedium)))
                            .togetherWith(fadeOut(animationSpec = spring(stiffness = Spring.StiffnessMedium)))
                    },
                    label = "recordsTopAction",
                ) { managing ->
                    ManageActionGroup {
                        if (managing) {
                            ManageActionIcon(
                                iconRes = Res.drawable.ic_check,
                                contentDescription = stringResource(Res.string.common_done),
                                onClick = { exitEdit() },
                                glass = false,
                            )
                            ManageActionIcon(
                                iconRes = Res.drawable.ic_delete,
                                contentDescription = stringResource(Res.string.common_delete_selected),
                                enabled = selectedCount > 0,
                                glass = false,
                                onClick = {
                                    dialog = if (isHistory) {
                                        RecordsDialog.DeleteSelectedHistory
                                    } else {
                                        RecordsDialog.DeleteSelectedCollect
                                    }
                                },
                            )
                        } else {
                            if ((isHistory || isCollect) && canEdit && searchReady) {
                                ManageActionIcon(
                                    iconRes = Res.drawable.ic_search,
                                    contentDescription = stringResource(Res.string.common_search),
                                    glass = false,
                                    onClick = { toggleSearch() },
                                )
                            }
                            if (canEdit) {
                                ManageActionIcon(
                                    iconRes = Res.drawable.ic_edit,
                                    contentDescription = stringResource(Res.string.common_edit),
                                    glass = false,
                                    onClick = {
                                        if (isHistory) historyVm.enterEdit() else collectVm.enterEdit()
                                    },
                                )
                            }
                            ManageActionIcon(
                                iconRes = Res.drawable.ic_delete,
                                glass = false,
                                contentDescription = if (isHistory) {
                                    stringResource(Res.string.history_clear)
                                } else {
                                    stringResource(Res.string.collect_clear)
                                },
                                onClick = {
                                    dialog = if (isHistory) {
                                        RecordsDialog.ClearHistory
                                    } else {
                                        RecordsDialog.ClearCollect
                                    }
                                },
                            )
                        }
                    }
                }
            }
        },
    ) { topPad, _ ->
        Column(modifier = Modifier.fillMaxSize()) {
            CapsuleSegmentedButton(
                options = listOf(
                    SegmentOption(
                        label = stringResource(Res.string.history_title),
                        value = RecordsMode.History,
                        iconPainter = painterResource(Res.drawable.ic_tab_history),
                    ),
                    SegmentOption(
                        label = stringResource(Res.string.common_collect),
                        value = RecordsMode.Collect,
                        iconPainter = painterResource(Res.drawable.ic_tab_collect),
                    ),
                    SegmentOption(
                        label = stringResource(Res.string.tab_download),
                        value = RecordsMode.Download,
                        iconPainter = painterResource(Res.drawable.ic_download),
                    ),
                ),
                selectedValue = mode,
                onOptionSelected = { mode = it },
                containerColor = MaterialTheme.colorScheme.surfaceBright,
                stableShape = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp + navStart, end = 16.dp, top = topPad + 8.dp),
            )
            AnimatedContent(
                targetState = mode,
                transitionSpec = {
                    val toRight = targetState.ordinal > initialState.ordinal
                    (
                        slideInHorizontally(spring(stiffness = Spring.StiffnessMedium)) { full ->
                            if (toRight) full / 4 else -full / 4
                        } + fadeIn(spring(stiffness = Spring.StiffnessMedium))
                        ).togetherWith(
                        slideOutHorizontally(spring(stiffness = Spring.StiffnessMedium)) { full ->
                            if (toRight) -full / 4 else full / 4
                        } + fadeOut(spring(stiffness = Spring.StiffnessMedium))
                    )
                },
                label = "recordsSegment",
            ) { m ->
                when (m) {
                    RecordsMode.History -> ProvideTmdbPosterLookup(historyVm) {
                        HistoryTab(
                            vm = historyVm,
                            listState = historyListState,
                            editMode = historyEdit,
                            selected = historySelected,
                            onToggleSelected = { historyVm.toggleSelected(it) },
                            onRequestDelete = { dialog = RecordsDialog.DeleteHistoryItem(it) },
                            navStart = navStart,
                            navBottom = navBottom,
                            searchQuery = historyQuery,
                            onSearchQueryChange = if (historySearch) {
                                { historyQuery = it }
                            } else {
                                null
                            },
                        )
                    }

                    RecordsMode.Download -> DownloadTab(
                        navStart = navStart,
                        navBottom = navBottom,
                    )

                    RecordsMode.Collect -> ProvideTmdbPosterLookup(collectVm) {
                        CollectTab(
                            vm = collectVm,
                            listState = collectListState,
                            editMode = collectEdit,
                            selected = collectSelected,
                            onToggleSelected = { collectVm.toggleSelected(it) },
                            onRequestDelete = { row ->
                                dialog = RecordsDialog.DeleteCollectItem(row.id, row.name.orEmpty())
                            },
                            navStart = navStart,
                            navBottom = navBottom,
                            searchQuery = collectQuery,
                            onSearchQueryChange = if (collectSearch) {
                                { collectQuery = it }
                            } else {
                                null
                            },
                        )
                    }
                }
            }
        }
    }

    when (val current = dialog) {
        null -> Unit

        RecordsDialog.ClearHistory -> ConfirmDeleteDialog(
            title = stringResource(Res.string.history_clear),
            text = stringResource(Res.string.history_clear_message),
            onConfirm = { historyVm.deleteAll() },
            onDismiss = { dialog = null },
        )

        RecordsDialog.ClearCollect -> ConfirmDeleteDialog(
            title = stringResource(Res.string.collect_clear),
            text = stringResource(Res.string.collect_clear_message),
            onConfirm = { collectVm.deleteAll() },
            onDismiss = { dialog = null },
        )

        RecordsDialog.DeleteSelectedHistory -> ConfirmDeleteDialog(
            title = stringResource(Res.string.common_delete_selected),
            text = stringResource(Res.string.history_delete_selected_message, historySelected.size),
            onConfirm = {
                val targets = historyItems.filter { HistoryViewModel.key(it) in historySelected }
                historyVm.deleteSelected(targets)
                exitEdit()
            },
            onDismiss = { dialog = null },
        )

        RecordsDialog.DeleteSelectedCollect -> ConfirmDeleteDialog(
            title = stringResource(Res.string.common_delete_selected),
            text = stringResource(Res.string.collect_delete_selected_message, collectSelected.size),
            onConfirm = {
                val targets = collectItems.filter { it.id in collectSelected }
                collectVm.deleteSelected(targets)
                exitEdit()
            },
            onDismiss = { dialog = null },
        )

        is RecordsDialog.DeleteHistoryItem -> ConfirmDeleteDialog(
            title = stringResource(Res.string.history_delete_title),
            text = stringResource(
                R.string.history_delete_message,
                current.item.name ?: stringResource(Res.string.common_unnamed),
            ),
            onConfirm = { historyVm.deleteSelected(listOf(current.item)) },
            onDismiss = { dialog = null },
        )

        is RecordsDialog.DeleteCollectItem -> ConfirmDeleteDialog(
            title = stringResource(Res.string.detail_uncollect),
            text = stringResource(
                R.string.collect_uncollect_message,
                current.name.ifEmpty { stringResource(Res.string.common_unnamed) },
            ),
            onConfirm = {
                collectItems.firstOrNull { it.id == current.id }?.let { collectVm.deleteSelected(listOf(it)) }
            },
            onDismiss = { dialog = null },
        )
    }
}
