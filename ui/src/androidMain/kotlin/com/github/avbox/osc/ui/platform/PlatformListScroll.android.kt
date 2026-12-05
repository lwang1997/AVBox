package com.github.avbox.osc.ui.platform

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** 手机端触摸拖动本来就支持滚动，不需要额外处理。 */
@Composable
actual fun Modifier.horizontalDragScroll(state: LazyListState): Modifier = this
