package com.github.avbox.osc.ui.page

import com.github.avbox.osc.bean.Movie
import com.github.avbox.osc.bean.MovieSort
import com.github.avbox.osc.bean.SourceBean
import com.github.avbox.osc.bean.VodInfo

/**
 * 首页分区列表的跨模块展示契约。
 *
 * PartitionState / Partition 原是 app 侧 HomeViewModel 的嵌套类型，
 * 下沉到 :ui 后 HomeGridLayout 才能真正成为无状态 Composable；
 * HomeViewModel 通过同包引用即可，无需 import。
 */
sealed interface PartitionState {
    data object Idle : PartitionState
    data object Loading : PartitionState
    data object Empty : PartitionState
    data object Ready : PartitionState
    data object Error : PartitionState
}

data class Partition(
    val sort: MovieSort.SortData,
    val state: PartitionState,
    val videos: List<Movie.Video>,
    val nextPage: Int,
    val maxPage: Int,
) {
    companion object {
        const val FIRST_PAGE = 1
    }

    val hasMore: Boolean get() = !(maxPage > 0 && nextPage > maxPage)
}

/** HomeGridLayout 的纯展示状态（由 app 薄壳 collect VM flow 后组装）。 */
data class HomeGridState(
    val continueWatching: List<VodInfo>,
    val playedPercents: Map<String, Int>,
    val episodeTotals: Map<String, Int>,
    val sorts: List<MovieSort.SortData>,
    val partitions: List<Partition>,
    val sourceKey: SourceBean?,
    val sortLoadFailed: Boolean,
    val activeSortId: String?,
)

/** HomeGridLayout 的动作回调。 */
data class HomeGridActions(
    val onSelectSort: (String) -> Unit,
    val onRefresh: () -> Unit,
    val onApplyFilter: (Partition, Map<String, String>) -> Unit,
    val onRetrySort: () -> Unit,
    val onRetryPartition: (Partition) -> Unit,
    val onLoadMore: (Partition) -> Unit,
)
