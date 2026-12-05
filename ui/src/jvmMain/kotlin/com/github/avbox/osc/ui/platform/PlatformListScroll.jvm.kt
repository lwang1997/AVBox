package com.github.avbox.osc.ui.platform

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalViewConfiguration
import kotlin.math.abs

@Composable
actual fun Modifier.horizontalDragScroll(state: LazyListState): Modifier {
    val touchSlop = LocalViewConfiguration.current.touchSlop
    return pointerInput(state, touchSlop) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            var dragging = false
            var accumulated = 0f
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed) break
                val dx = change.positionChange().x
                accumulated += dx
                if (!dragging && abs(accumulated) > touchSlop) dragging = true
                if (dragging && dx != 0f) {
                    // Initial 阶段先消费，避免同一拖拽再被卡片点击手势当成点击
                    change.consume()
                    state.dispatchRawDelta(-dx)
                }
            }
        }
    }
}
