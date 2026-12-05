package com.github.avbox.osc.ui.platform

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * 鼠标拖拽横向滚动。
 *
 * Compose Desktop 的滚动容器只响应滚轮，鼠标按住拖动不会滚动（横向卡片行因此无法
 * 看到右侧被裁掉的内容）；这里补一个桌面端实现。手机端触摸拖动本来就有效，actual 为 no-op。
 */
@Composable
expect fun Modifier.horizontalDragScroll(state: LazyListState): Modifier
