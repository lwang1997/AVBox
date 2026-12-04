package com.github.avbox.osc.ui

import com.github.avbox.osc.bean.TmdbPerson
import com.github.avbox.osc.bean.VodInfo

/**
 * 详情页 VM 的纯展示状态类型。原先嵌在 app 侧 `DetailViewModel` 里，
 * T5d 下沉 `:ui` 时抽出为顶层类型，供共享 Composable 与契约接口引用。
 */

/** 详情页加载门状态。 */
sealed interface DetailPageState {
    data object Loading : DetailPageState
    data class Empty(val msg: String? = null) : DetailPageState
    data object Ready : DetailPageState
}

/** 详情信息快照（rev 用于强制刷新 Compose）。 */
data class VodUiSnapshot(val rev: Int, val info: VodInfo)

data class TmdbImagesState(val key: List<Any?>, val paths: List<String>?)

data class TmdbPersonState(val id: Int, val epoch: Int, val person: TmdbPerson?, val loading: Boolean)

data class TmdbPosterPathState(val key: List<Any?>, val path: String?)
