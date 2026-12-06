package com.github.avbox.osc.ui.platform

import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * Hero 轮播的鼠标拖拽翻页。
 *
 * Compose Desktop 的 Pager 只响应触摸拖拽（桌面鼠标按住拖动不会翻页）；这里补一个桌面端实现，
 * 松手后吸附到最近一页。手机端触摸拖拽本来就有效，actual 为 no-op。
 */
@Composable
expect fun Modifier.horizontalDragPager(state: PagerState): Modifier
