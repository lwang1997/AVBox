package com.github.avbox.desktop.page

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp
import com.github.avbox.desktop.data.DesktopConfigRepository
import com.github.avbox.desktop.data.DesktopGraph
import com.github.avbox.desktop.data.DesktopSourceClient
import com.github.avbox.osc.bean.SourceBean
import com.github.avbox.osc.bean.VodInfo
import com.github.avbox.osc.data.CurrentSubscription
import com.github.avbox.osc.data.EpisodeTotals
import com.github.avbox.osc.data.PlaybackProgress
import com.github.avbox.osc.data.VodCollect
import com.github.avbox.osc.ui.components.AppTopBarScaffold
import com.github.avbox.osc.ui.page.CollectRowModel
import com.github.avbox.osc.ui.page.CollectTab
import com.github.avbox.osc.ui.page.HistoryTab
import com.github.avbox.osc.ui.page.ManageActionGroup
import com.github.avbox.osc.ui.page.ManageActionIcon
import com.github.avbox.osc.ui.page.SEARCH_MIN_ITEMS
import com.github.avbox.osc.ui.page.filterByName
import com.github.avbox.osc.ui.page.filterHistoryItems
import com.github.avbox.osc.ui.page.vodKey
import com.github.avbox.osc.ui.platform.PlatformBackHandler
import com.github.avbox.osc.ui.platform.PlatformLoadingIndicator
import com.github.avbox.osc.ui.components.CapsuleSegmentedButton
import com.github.avbox.osc.ui.platform.PlatformToast
import com.github.avbox.osc.ui.platform.SegmentOption
import com.github.avbox.osc.ui.settings.UiSettingsState
import com.github.avbox.osc.util.HistoryHelper
import com.github.avbox.osc.util.SiteManageRules
import kotlinx.coroutines.flow.combine
import com.github.avbox.ui.resources.Res
import com.github.avbox.ui.resources.collect_clear
import com.github.avbox.ui.resources.collect_clear_message
import com.github.avbox.ui.resources.collect_delete_selected_message
import com.github.avbox.ui.resources.collect_uncollect_message
import com.github.avbox.ui.resources.common_cancel
import com.github.avbox.ui.resources.common_collect
import com.github.avbox.ui.resources.common_delete
import com.github.avbox.ui.resources.common_delete_selected
import com.github.avbox.ui.resources.common_done
import com.github.avbox.ui.resources.common_edit
import com.github.avbox.ui.resources.common_search
import com.github.avbox.ui.resources.common_unnamed
import com.github.avbox.ui.resources.detail_uncollect
import com.github.avbox.ui.resources.history_clear
import com.github.avbox.ui.resources.history_clear_message
import com.github.avbox.ui.resources.history_delete_message
import com.github.avbox.ui.resources.history_delete_selected_message
import com.github.avbox.ui.resources.history_delete_title
import com.github.avbox.ui.resources.history_title
import com.github.avbox.ui.resources.ic_check
import com.github.avbox.ui.resources.ic_delete
import com.github.avbox.ui.resources.ic_download
import com.github.avbox.ui.resources.ic_edit
import com.github.avbox.ui.resources.ic_search
import com.github.avbox.ui.resources.ic_tab_collect
import com.github.avbox.ui.resources.ic_tab_history
import com.github.avbox.ui.resources.tab_download
import com.github.avbox.ui.resources.tab_records
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** 记录查询上限（Room observe + 内存排序）。 */
private const val RECORDS_QUERY_LIMIT = 200

private enum class RecordsMode { History, Collect, Download }

private sealed interface RecordsDialog {
    data object ClearHistory : RecordsDialog
    data object ClearCollect : RecordsDialog
    data object DeleteSelectedHistory : RecordsDialog
    data object DeleteSelectedCollect : RecordsDialog
    data class DeleteHistoryItem(val item: VodInfo) : RecordsDialog
    data class DeleteCollectItem(val item: VodCollect) : RecordsDialog
}

/**
 * 桌面端「记录」页：与手机端同一个 `:ui` [HistoryTab] / [CollectTab]
 * （网格 + 进度环 + 长按菜单），数据来自 Room（DesktopGraph）。
 *
 * 顶栏、管理态、清空/批量删除与手机端 RecordsPage 对齐，避免桌面版看起来像半成品。
 */
@Composable
fun DesktopRecordsPage(
    repo: DesktopConfigRepository,
    client: DesktopSourceClient,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    /** 从设置页「下载管理」入口跳入时置 true：首次组合直接落在下载分段。 */
    startAtDownload: Boolean = false,
    /** 已切到下载分段后回调，供主壳清掉一次性标志。 */
    onDownloadTabShown: () -> Unit = {},
    /** 二级页面（详情）开关：进入后隐藏左侧 tab 栏。 */
    onSecondaryOpenChange: (Boolean) -> Unit = {},
    /** 详情页开关：与原版一致，详情内容从窗口顶部开始。 */
    onDetailOpenChange: (Boolean) -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    var detailTarget by remember { mutableStateOf<DetailTarget?>(null) }
    var mode by remember {
        mutableStateOf(if (startAtDownload) RecordsMode.Download else RecordsMode.History)
    }
    var dialog by remember { mutableStateOf<RecordsDialog?>(null) }

    var historyItems by remember { mutableStateOf<List<VodInfo>?>(null) }
    var collectItems by remember { mutableStateOf<List<VodCollect>?>(null) }
    var sourcesReady by remember { mutableStateOf(repo.loaded) }

    var editMode by remember { mutableStateOf(false) }
    var selectedHistory by remember { mutableStateOf<Set<String>>(emptySet()) }
    var selectedCollect by remember { mutableStateOf<Set<Int>>(emptySet()) }
    // 播放记录 / 收藏搜索：顶栏放大镜开关 + 搜索词；只过滤展示，不改原始数据
    var historySearch by remember { mutableStateOf(false) }
    var historyQuery by remember { mutableStateOf("") }
    var collectSearch by remember { mutableStateOf(false) }
    var collectQuery by remember { mutableStateOf("") }

    val playedPercents by PlaybackProgress.percents.collectAsState()
    val incognito = remember { HistoryHelper.isIncognito() }

    val isHistory = mode == RecordsMode.History
    val isCollect = mode == RecordsMode.Collect
    val canEdit = if (isHistory) {
        !incognito && !historyItems.isNullOrEmpty()
    } else {
        !collectItems.isNullOrEmpty()
    }
    val selectedCount = if (isHistory) selectedHistory.size else selectedCollect.size
    // 一屏半以内不用搜索；但搜索开着时按钮必须保留，否则收不回去
    val searchReady = when {
        isHistory -> (historyItems?.size ?: 0) >= SEARCH_MIN_ITEMS || historySearch
        isCollect -> (collectItems?.size ?: 0) >= SEARCH_MIN_ITEMS || collectSearch
        else -> false
    }

    fun exitEdit() {
        editMode = false
        selectedHistory = emptySet()
        selectedCollect = emptySet()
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

    val secondaryOpen = detailTarget != null
    LaunchedEffect(secondaryOpen) { onSecondaryOpenChange(secondaryOpen) }
    LaunchedEffect(detailTarget != null) { onDetailOpenChange(detailTarget != null) }
    DisposableEffect(Unit) {
        onDispose {
            onSecondaryOpenChange(false)
            onDetailOpenChange(false)
        }
    }
    // 从设置页跳入：即使记录页已被 Pager 复用（mode 停在别处）也要落到下载分段；
    // 清标志的回调让主壳把一次性开关复位，避免下次进记录页又强制落在下载。
    LaunchedEffect(startAtDownload) {
        if (startAtDownload) {
            mode = RecordsMode.Download
            onDownloadTabShown()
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
        filterHistoryItems(historyItems.orEmpty(), historyQuery)
    }
    val visibleCollect = remember(collectItems, collectQuery) {
        filterByName(collectItems.orEmpty(), collectQuery) { it.name }
    }
    LaunchedEffect(visibleHistory) {
        val ids = visibleHistory.map { vodKey(it) }.toSet()
        if (selectedHistory != selectedHistory.intersect(ids)) selectedHistory = selectedHistory.intersect(ids)
        if (ids.isEmpty()) editMode = false
    }
    LaunchedEffect(visibleCollect) {
        val ids = visibleCollect.map { it.id }.toSet()
        if (selectedCollect != selectedCollect.intersect(ids)) selectedCollect = selectedCollect.intersect(ids)
        if (ids.isEmpty()) editMode = false
    }
    PlatformBackHandler(enabled = editMode || historySearch || collectSearch) {
        if (editMode) {
            exitEdit()
        } else if (historySearch) {
            historySearch = false
            historyQuery = ""
        } else {
            collectSearch = false
            collectQuery = ""
        }
    }

    // 只在这里触发一次配置装载：冷启动拉网络时避免和收藏流各拉一遍
    LaunchedEffect(repo) {
        if (!repo.loaded) repo.load(useCache = true)
        sourcesReady = repo.loaded
        // 记录按线路（cid）隔离，与手机端同一规则；Room 流在 DB 变化时自动重发
        // 叠加站点管理状态：被隐藏 / 受密码保护且锁定的站点，其观看记录一并隐藏
        combine(
            DesktopGraph.historyRepository.observeVodRecords(CurrentSubscription.cid(), RECORDS_QUERY_LIMIT),
            SiteManageRules.version,
        ) { records, _ -> records }
            .collect { records ->
                val apiUrl = repo.apiUrl
                historyItems = records
                    .filterNot { SiteManageRules.isSiteHidden(apiUrl, it.sourceKey) }
                    .sortedByDescending { it.updateTime }
            }
    }
    LaunchedEffect(repo) {
        DesktopGraph.collectRepository.observeAll()
            .collect { items -> collectItems = items.sortedByDescending { it.updateTime } }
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

    fun openDetail(vodId: String?, sourceKey: String?, title: String?, pic: String?) {
        if (vodId.isNullOrEmpty()) return
        scope.launch {
            val source = if (sourceKey.isNullOrEmpty()) {
                repo.homeSource()
            } else {
                findSource(repo, sourceKey)
            }
            if (source == null) {
                PlatformToast.show("站点不可用：" + (sourceKey ?: title.orEmpty()))
            } else {
                detailTarget = DetailTarget(source, vodId, title.orEmpty(), pic)
            }
        }
    }

    val layoutDirection = LocalLayoutDirection.current
    val navStart = contentPadding.calculateStartPadding(layoutDirection)
    val navBottom = contentPadding.calculateBottomPadding()
    val navEnd = contentPadding.calculateEndPadding(layoutDirection)

    AppTopBarScaffold(
        // 与手机端一致：记录页顶栏固定不折叠，滚动时用毛玻璃挡住下方内容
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
            // 下载分段由 Download 内容自己管理，顶栏不显示编辑/删除
            if (mode != RecordsMode.Download) {
            ManageActionGroup {
                if (editMode) {
                    ManageActionIcon(
                        iconRes = Res.drawable.ic_check,
                        contentDescription = stringResource(Res.string.common_done),
                        onClick = { exitEdit() },
                        glass = false,
                    )
                    if (selectedCount > 0) {
                        ManageActionIcon(
                            iconRes = Res.drawable.ic_delete,
                            contentDescription = stringResource(Res.string.common_delete_selected),
                            glass = false,
                            onClick = {
                                dialog = if (isHistory) {
                                    RecordsDialog.DeleteSelectedHistory
                                } else {
                                    RecordsDialog.DeleteSelectedCollect
                                }
                            },
                        )
                    }
                } else {
                    // 与手机端同一套判定：非无痕有记录 / 有收藏，且达到阈值或搜索已打开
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
                            onClick = { editMode = true },
                            glass = false,
                        )
                    }
                    if (canEdit) {
                        ManageActionIcon(
                            iconRes = Res.drawable.ic_delete,
                            contentDescription = stringResource(
                                if (isHistory) Res.string.history_clear else Res.string.collect_clear,
                            ),
                            glass = false,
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
        Column(modifier = Modifier.fillMaxSize().padding(top = topPad)) {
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
                // 与共享 RecordsPage 一致：surfaceBright 胶囊 + 稳定形状
                containerColor = MaterialTheme.colorScheme.surfaceBright,
                stableShape = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp + navStart, end = 16.dp + navEnd, top = 8.dp),
            )

            when (mode) {
                RecordsMode.History -> {
                    val list = historyItems
                    if (list == null) {
                        Box(
                            modifier = Modifier.fillMaxSize().padding(bottom = navBottom),
                            contentAlignment = Alignment.Center,
                        ) {
                            PlatformLoadingIndicator(Modifier.size(64.dp))
                        }
                    } else {
                        HistoryTab(
                            items = list,
                            loading = false,
                            incognito = incognito,
                            episodeTotals = EpisodeTotals.snapshot(),
                            playedPercents = if (incognito) emptyMap() else playedPercents,
                            placementAnim = false,
                            listState = rememberLazyGridState(),
                            editMode = editMode,
                            selected = selectedHistory,
                            onToggleSelected = { key ->
                                selectedHistory = if (key in selectedHistory) {
                                    selectedHistory - key
                                } else {
                                    selectedHistory + key
                                }
                            },
                            onRequestDelete = { item -> dialog = RecordsDialog.DeleteHistoryItem(item) },
                            onOpenDetail = { item -> openDetail(item.id, item.sourceKey, item.name, item.pic) },
                            onSearchTitle = { keyword ->
                                PlatformToast.show("请到首页顶栏搜索「" + keyword + "」")
                            },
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
                }

                RecordsMode.Download -> DesktopDownloadsContent(
                    navStart = navStart,
                    navBottom = navBottom,
                    modifier = Modifier.fillMaxSize(),
                )

                RecordsMode.Collect -> {
                    val items = collectItems
                    if (items == null) {
                        Box(
                            modifier = Modifier.fillMaxSize().padding(bottom = navBottom),
                            contentAlignment = Alignment.Center,
                        ) {
                            PlatformLoadingIndicator(Modifier.size(64.dp))
                        }
                    } else {
                        val byId = items.associateBy { it.id }
                        val knownKeys = if (sourcesReady) {
                            repo.sites().mapNotNull { it.key }.toSet()
                        } else {
                            emptySet()
                        }
                        val currentCid = DesktopGraph.collectRepository.currentCid()
                        val rows = items.map { item ->
                            CollectRowModel(
                                id = item.id,
                                cid = item.cid,
                                vodId = item.vodId,
                                sourceKey = item.sourceKey,
                                name = item.name,
                                pic = item.pic,
                            )
                        }
                        // 与手机端同一判定：订阅源换了 / 站点已从配置移除 → 标灰
                        val unavailable = if (!sourcesReady) {
                            emptySet()
                        } else {
                            items.filter { item ->
                                val cid = item.cid.orEmpty()
                                if (cid.isNotEmpty() && cid != currentCid) {
                                    true
                                } else {
                                    (cid.isEmpty() || cid == currentCid) && item.sourceKey !in knownKeys
                                }
                            }.mapNotNull { it.sourceKey }.toSet()
                        }
                        CollectTab(
                            items = rows,
                            loading = false,
                            placementAnim = false,
                            unavailableKeys = unavailable,
                            columns = UiSettingsState.config.collectColumns,
                            listState = rememberLazyGridState(),
                            editMode = editMode,
                            selected = selectedCollect,
                            onToggleSelected = { id ->
                                selectedCollect = if (id in selectedCollect) {
                                    selectedCollect - id
                                } else {
                                    selectedCollect + id
                                }
                            },
                            onRequestDelete = { row ->
                                byId[row.id]?.let { dialog = RecordsDialog.DeleteCollectItem(it) }
                            },
                            onOpenItem = { row -> openDetail(row.vodId, row.sourceKey, row.name, row.pic) },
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

        RecordsDialog.ClearHistory -> ConfirmDialog(
            title = stringResource(Res.string.history_clear),
            text = stringResource(Res.string.history_clear_message),
            onConfirm = { scope.launch { DesktopGraph.historyRepository.deleteVodRecordAll() } },
            onDismiss = { dialog = null },
        )

        RecordsDialog.ClearCollect -> ConfirmDialog(
            title = stringResource(Res.string.collect_clear),
            text = stringResource(Res.string.collect_clear_message),
            onConfirm = { scope.launch { DesktopGraph.collectRepository.deleteVodCollectAll() } },
            onDismiss = { dialog = null },
        )

        RecordsDialog.DeleteSelectedHistory -> ConfirmDialog(
            title = stringResource(Res.string.common_delete_selected),
            text = stringResource(Res.string.history_delete_selected_message, selectedHistory.size),
            onConfirm = {
                val targets = historyItems.orEmpty().filter { vodKey(it) in selectedHistory }
                scope.launch {
                    targets.forEach { DesktopGraph.historyRepository.deleteVodRecord(it.sourceKey, it) }
                }
                exitEdit()
            },
            onDismiss = { dialog = null },
        )

        RecordsDialog.DeleteSelectedCollect -> ConfirmDialog(
            title = stringResource(Res.string.common_delete_selected),
            text = stringResource(Res.string.collect_delete_selected_message, selectedCollect.size),
            onConfirm = {
                val ids = selectedCollect
                scope.launch {
                    ids.forEach { DesktopGraph.collectRepository.deleteVodCollect(it) }
                }
                exitEdit()
            },
            onDismiss = { dialog = null },
        )

        is RecordsDialog.DeleteHistoryItem -> ConfirmDialog(
            title = stringResource(Res.string.history_delete_title),
            text = stringResource(
                Res.string.history_delete_message,
                current.item.name ?: stringResource(Res.string.common_unnamed),
            ),
            onConfirm = {
                scope.launch {
                    DesktopGraph.historyRepository.deleteVodRecord(current.item.sourceKey, current.item)
                }
            },
            onDismiss = { dialog = null },
        )

        is RecordsDialog.DeleteCollectItem -> ConfirmDialog(
            title = stringResource(Res.string.detail_uncollect),
            text = stringResource(
                Res.string.collect_uncollect_message,
                current.item.name ?: stringResource(Res.string.common_unnamed),
            ),
            onConfirm = {
                scope.launch { DesktopGraph.collectRepository.deleteVodCollect(current.item.id) }
            },
            onDismiss = { dialog = null },
        )
    }
}

@Composable
private fun ConfirmDialog(
    title: String,
    text: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = {
            TextButton(onClick = {
                onConfirm()
                onDismiss()
            }) { Text(stringResource(Res.string.common_delete)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(Res.string.common_cancel)) }
        },
    )
}

/** 从配置仓库里按 key 找源（历史/收藏只存了 sourceKey；原源已删则返回 null）。 */
private suspend fun findSource(repo: DesktopConfigRepository, key: String): SourceBean? {
    repo.load(useCache = true)
    return repo.sites().firstOrNull { it.key == key }
}
