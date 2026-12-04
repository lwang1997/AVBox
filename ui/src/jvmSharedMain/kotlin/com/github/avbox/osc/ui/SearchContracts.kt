package com.github.avbox.osc.ui

import com.github.avbox.osc.bean.Movie

/**
 * 搜索结果的跨模块展示契约。
 *
 * 原先是 app 侧 SearchViewModel 的嵌套类；下沉到 :ui 后，SearchScreens / SearchListScreens /
 * SearchHits 这几个纯展示 Composable 才能进共享层。SearchViewModel 仍留 app，引用这里的类型。
 */
enum class SearchResultState { Pending, Done }

data class SearchSourceResult(
    val sourceKey: String,
    val sourceName: String,
    val state: SearchResultState,
    val videos: List<Movie.Video>,
    val arrivedAt: Int = Int.MAX_VALUE,
    val page: Int = 1,
    val hasMore: Boolean = false,
    val loadingMore: Boolean = false,
    val matchedTitle: String? = null,
)
