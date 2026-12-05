package com.github.avbox.desktop.page

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.avbox.desktop.data.DesktopConfigRepository
import com.github.avbox.desktop.data.DesktopGraph
import com.github.avbox.desktop.data.DesktopSourceClient
import com.github.avbox.osc.bean.SourceBean
import com.github.avbox.osc.bean.VodInfo
import com.github.avbox.osc.data.CurrentSubscription
import com.github.avbox.osc.data.PlaybackProgress
import com.github.avbox.osc.ui.page.HistoryTab
import com.github.avbox.osc.ui.platform.PlatformLoadingIndicator
import com.github.avbox.osc.util.HistoryHelper
import kotlinx.coroutines.launch

/** 记录查询上限（Room observe + 内存排序）。 */
private const val RECORDS_QUERY_LIMIT = 200

/**
 * 桌面端「记录」页：与手机端同一个 `:ui` [HistoryTab]（网格 + 进度环 + 长按菜单），
 * 数据来自 Room 历史记录（DesktopGraph.historyRepository）。
 */
@Composable
fun DesktopRecordsPage(
    repo: DesktopConfigRepository,
    client: DesktopSourceClient,
    contentPadding: PaddingValues = PaddingValues(0.dp),
) {
    val scope = rememberCoroutineScope()
    var detailTarget by remember { mutableStateOf<DetailTarget?>(null) }
    var playerTarget by remember { mutableStateOf<PlayerLaunch?>(null) }

    var items by remember { mutableStateOf<List<VodInfo>?>(null) }
    val playedPercents by PlaybackProgress.percents.collectAsState()
    val incognito = remember { HistoryHelper.isIncognito() }

    LaunchedEffect(repo) {
        if (!repo.loaded) repo.load(useCache = true)
        // 记录按线路（cid）隔离，与手机端同一规则；Room 流在 DB 变化时自动重发
        DesktopGraph.historyRepository.observeVodRecords(CurrentSubscription.cid(), RECORDS_QUERY_LIMIT)
            .collect { records -> items = records.sortedByDescending { it.updateTime } }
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
            onBack = { detailTarget = null },
            onPlay = { url, label, episodes, index, playFlag ->
                playerTarget = PlayerLaunch(url, label, episodes, index, client, detail.source, playFlag)
            },
        )
        return
    }

    val list = items
    if (list == null) {
        PlatformLoadingIndicator(Modifier)
        return
    }

    fun openRecord(item: VodInfo) {
        scope.launch {
            val source = item.sourceKey?.let { key -> findSource(repo, key) }
            if (source != null) {
                detailTarget = DetailTarget(source, item.id.orEmpty(), item.name.orEmpty(), item.pic)
            }
        }
    }

    HistoryTab(
        items = list,
        loading = false,
        incognito = incognito,
        episodeTotals = emptyMap(),
        playedPercents = if (incognito) emptyMap() else playedPercents,
        placementAnim = false,
        listState = rememberLazyGridState(),
        editMode = false,
        selected = emptySet(),
        onToggleSelected = {},
        onRequestDelete = { item ->
            scope.launch {
                DesktopGraph.historyRepository.deleteVodRecord(item.sourceKey, item)
            }
        },
        onOpenDetail = ::openRecord,
        onSearchTitle = { /* 桌面搜索入口在浏览页顶栏 */ },
        navStart = contentPadding.calculateLeftPadding(androidx.compose.ui.unit.LayoutDirection.Ltr),
        navBottom = contentPadding.calculateBottomPadding(),
    )
}

/** 从配置仓库里按 key 找源（历史记录只存了 sourceKey）。 */
private suspend fun findSource(repo: DesktopConfigRepository, key: String): SourceBean? {
    repo.load(useCache = true)
    return repo.sites().firstOrNull { it.key == key }
        ?: repo.sites().firstOrNull() // 找不到原源时退回首源（跨线路记录）
}
