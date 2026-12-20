package com.github.avbox.desktop.page

import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import com.github.avbox.desktop.data.DesktopGraph
import com.github.avbox.osc.ui.components.VodCardMenuState
import com.github.avbox.osc.ui.components.rememberVodCardMenuState
import com.github.avbox.osc.ui.components.toVodInfo
import kotlinx.coroutines.launch

/**
 * 桌面端卡片长按菜单（收藏 / 搜相似）的统一状态工厂。
 *
 * 首页、分区页、搜索页共用同一套收藏仓储语义，避免各页各写一份重复的
 * `rememberVodCardMenuState` 样板。调用方只需再挂一个 `VodCardMenu(vodMenu, onSearchSimilar)`。
 */
@Composable
internal fun rememberDesktopVodCardMenu(): VodCardMenuState {
    val scope = rememberCoroutineScope()
    return rememberVodCardMenuState(
        lookupCollected = { video ->
            DesktopGraph.collectRepository.isVodCollect(video.sourceKey, video.id)
        },
        onCollectToggle = { video, toCollect ->
            scope.launch {
                if (toCollect) {
                    DesktopGraph.collectRepository.insertVodCollect(video.sourceKey, toVodInfo(video))
                } else {
                    DesktopGraph.collectRepository.deleteVodCollect(video.sourceKey, toVodInfo(video))
                }
            }
        },
    )
}
