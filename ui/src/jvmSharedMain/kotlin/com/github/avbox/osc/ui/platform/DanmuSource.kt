package com.github.avbox.osc.ui.platform

import com.github.avbox.osc.bean.DanmuSearchResult

/**
 * 弹幕能力端口。
 *
 * 弹幕搜索/加载原本直接调 `api/DanmuApi`（Android 侧），`ui` 不能反向依赖；
 * `:app` / `:desktop` 在启动时注入实现。
 */
object DanmuSource {
    var search: suspend (keyword: String, episode: String) -> Result<List<DanmuSearchResult>> = { _, _ ->
        Result.failure(IllegalStateException("DanmuSource.search not installed"))
    }

    var load: suspend (result: DanmuSearchResult) -> Result<String> = { _ ->
        Result.failure(IllegalStateException("DanmuSource.load not installed"))
    }

    var cancel: () -> Unit = {}

    /**
     * 当前订阅源自带的弹幕接口地址（已做过本地端口替换），空串表示没有。
     *
     * 设置页用它区分"已设置 / 跟随线路 / 未设置"三种状态，实现落在 `api/DanmakuApi`。
     */
    var lineApiUrl: () -> String = { "" }
}
