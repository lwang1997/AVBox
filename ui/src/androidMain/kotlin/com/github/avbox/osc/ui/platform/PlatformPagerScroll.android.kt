package com.github.avbox.osc.ui.platform

import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

@Composable
actual fun Modifier.horizontalDragPager(state: PagerState): Modifier = this
