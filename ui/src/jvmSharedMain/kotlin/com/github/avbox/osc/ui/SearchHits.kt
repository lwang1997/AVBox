package com.github.avbox.osc.ui

public object SearchHits {

    public fun sources(results: List<SearchSourceResult>): List<SearchSourceResult> =
        results.filter { it.videos.isNotEmpty() }.sortedBy { it.arrivedAt }
}
