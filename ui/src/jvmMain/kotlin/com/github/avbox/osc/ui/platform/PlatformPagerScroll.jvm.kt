package com.github.avbox.osc.ui.platform

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalViewConfiguration
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
actual fun Modifier.horizontalDragPager(state: PagerState): Modifier {
    val touchSlop = LocalViewConfiguration.current.touchSlop
    val scope = rememberCoroutineScope()
    return pointerInput(state, touchSlop) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            var dragging = false
            var accumulated = 0f
            var dispatched = false
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed) break
                val dx = change.positionChange().x
                accumulated += dx
                if (!dragging && abs(accumulated) > touchSlop) dragging = true
                if (dragging && dx != 0f) {
                    // Initial 阶段先消费，避免同一拖拽再被页面 clickable 当成点击
                    change.consume()
                    state.dispatchRawDelta(-dx)
                    dispatched = true
                }
            }
            if (dispatched && state.pageCount > 0) {
                val target = (state.currentPage + state.currentPageOffsetFraction).roundToInt()
                scope.launch {
                    state.animateScrollToPage(target.coerceIn(0, state.pageCount - 1))
                }
            }
        }
    }
}
