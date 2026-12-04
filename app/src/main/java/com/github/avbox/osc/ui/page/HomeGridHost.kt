package com.github.avbox.osc.ui.page

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.github.avbox.osc.bean.Movie
import com.github.avbox.osc.bean.VodInfo
import androidx.compose.ui.unit.Dp

/**
 * HomeGridLayout 的 app 薄壳：collect HomeViewModel 的 flow，组装成 :ui 的纯展示契约。
 * 文件名与 :ui 侧不同（HomeGridHost vs HomeGridLayout），避免同包同名 JVM 类冲突。
 */
@Composable
fun HomeGridHost(
    vm: HomeViewModel,
    topPadding: Dp,
    contentPadding: PaddingValues,
    pullState: PullToRefreshState,
    onCardClick: (Movie.Video) -> Unit,
    onCardLongClick: (Movie.Video) -> Unit,
    onOpenRecords: () -> Unit = {},
    onOpenContinue: (VodInfo) -> Unit,
) {
    val continueWatching by vm.continueWatching.collectAsStateWithLifecycle()
    val playedPercents by vm.playedPercents.collectAsStateWithLifecycle()
    val episodeTotals by vm.episodeTotals.collectAsStateWithLifecycle()
    val sorts by vm.sorts.collectAsStateWithLifecycle()
    val partitions by vm.partitions.collectAsStateWithLifecycle()
    val sourceKey by vm.currentSource.collectAsStateWithLifecycle()
    val sortLoadFailed by vm.sortLoadFailed.collectAsStateWithLifecycle()
    val activeSortId by vm.activeSortId.collectAsStateWithLifecycle()

    HomeGridLayout(
        state = HomeGridState(
            continueWatching = continueWatching,
            playedPercents = playedPercents,
            episodeTotals = episodeTotals,
            sorts = sorts,
            partitions = partitions,
            sourceKey = sourceKey,
            sortLoadFailed = sortLoadFailed,
            activeSortId = activeSortId,
        ),
        actions = HomeGridActions(
            onSelectSort = vm::ensureLoaded,
            onRefresh = vm::reload,
            onApplyFilter = vm::applyFilter,
            onRetrySort = vm::retrySort,
            onRetryPartition = vm::retryPartition,
            onLoadMore = vm::loadMorePartition,
        ),
        topPadding = topPadding,
        contentPadding = contentPadding,
        pullState = pullState,
        onCardClick = onCardClick,
        onCardLongClick = onCardLongClick,
        onOpenRecords = onOpenRecords,
        onOpenContinue = onOpenContinue,
    )
}
