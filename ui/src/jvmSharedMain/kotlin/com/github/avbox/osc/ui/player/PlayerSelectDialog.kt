package com.github.avbox.osc.ui.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.player.state.SelectDialogState
import kotlinx.coroutines.launch

@Composable
fun PlayerSelectDialog(
    dialogState: SelectDialogState,
    onDismiss: () -> Unit,
    /**
     * 打开时把当前项滚到可见位置（桌面端开启：集数多时不用从第一集手动往下翻）。
     * 默认关闭，保持手机端原有表现。
     */
    scrollToSelected: Boolean = false,
    /**
     * 右侧可拖动滚动条（桌面端开启：鼠标滚轮以外还能直接拖着定位）。
     * 默认关闭，手机端不加这条竖条。
     */
    showScrollbar: Boolean = false,
) {
    PlayerDialog(onDismiss = onDismiss) {
        val dismiss = LocalPlayerSheetDismiss.current
        // 默认停在当前项上方留出几条上下文，避免它顶在列表第一行
        val listState = rememberLazyListState(
            initialFirstVisibleItemIndex = if (scrollToSelected) {
                (dialogState.defaultIndex - 3).coerceAtLeast(0)
            } else {
                0
            },
        )
        SheetPanel(width = playerDim(480f)) {
            Spacer(Modifier.height(playerDim(20f)))
            SheetTitle(dialogState.tip)
            Spacer(Modifier.height(playerDim(10f)))
            Box(
                Modifier
                    .padding(horizontal = playerDim(30f))
                    .heightIn(max = playerDim(410f)),
            ) {
                LazyColumn(
                    Modifier
                        .fillMaxWidth()
                        .padding(end = if (showScrollbar) playerDim(12f) else 0.dp),
                    state = listState,
                    verticalArrangement = Arrangement.spacedBy(playerDim(10f)),
                ) {
                    items(dialogState.items.size) { index ->
                        SelectDialogItem(
                            text = dialogState.items[index],
                            selected = index == dialogState.defaultIndex,
                            onClick = {
                                if (index != dialogState.defaultIndex) {
                                    dialogState.onSelected(index)
                                    dismiss()
                                }
                            },
                        )
                    }
                }
                if (showScrollbar) {
                    // matchParentSize：不参与父容器测量，只贴合列表实际高度（条目少时弹窗不会被撑高）
                    Box(Modifier.matchParentSize(), contentAlignment = Alignment.CenterEnd) {
                        VerticalScrollThumb(
                            state = listState,
                            modifier = Modifier.fillMaxHeight(),
                        )
                    }
                }
            }
            Spacer(Modifier.height(playerDim(30f)))
        }
    }
}

/**
 * 列表右侧的滚动条：拖动手柄按比例定位，点/拖轨道空白处直接跳转。
 *
 * 只用公共 Compose API 实现（不放 `VerticalScrollbar`：那个是桌面专有 API，
 * 这个文件在 `jvmSharedMain` 里会一起编到 Android 上）。
 */
@Composable
private fun VerticalScrollThumb(
    state: LazyListState,
    modifier: Modifier = Modifier,
) {
    val layout = state.layoutInfo
    val total = layout.totalItemsCount
    val visible = layout.visibleItemsInfo
    if (total <= visible.size || visible.isEmpty()) return

    val scope = rememberCoroutineScope()
    val avgItem = visible.sumOf { it.size }.toFloat() / visible.size
    val viewportPx = (layout.viewportEndOffset - layout.viewportStartOffset).toFloat()
    val contentPx = avgItem * total
    if (avgItem <= 0f || viewportPx <= 0f || contentPx <= viewportPx) return
    val maxScroll = contentPx - viewportPx
    val scrollPx = (state.firstVisibleItemIndex * avgItem + state.firstVisibleItemScrollOffset)
        .coerceIn(0f, maxScroll)
    val thumbRatio = (viewportPx / contentPx).coerceIn(0.06f, 1f)
    val minThumbHeight = playerDim(24f)
    var trackHeight by remember { mutableStateOf(0f) }
    // 颜色跟主题走：弹窗底色是浅色（亮色主题）时白色滚动条完全看不见
    val thumbColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f)
    val trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)

    Canvas(
        modifier
            // 轨道 12dp：可点击/拖动区域大一点，视觉上的条只画中间 6dp
            .width(playerDim(12f))
            .fillMaxHeight()
            .onSizeChanged { trackHeight = it.height.toFloat() }
            .pointerInput(total, maxScroll, trackHeight, thumbRatio) {
                fun jumpTo(y: Float) {
                    val ratio = (y / trackHeight.coerceAtLeast(1f)).coerceIn(0f, 1f)
                    val target = ratio * maxScroll
                    val index = (target / avgItem).toInt().coerceIn(0, total - 1)
                    val offset = (target - index * avgItem).toInt().coerceAtLeast(0)
                    scope.launch { state.scrollToItem(index, offset) }
                }

                detectDragGestures(
                    onDragStart = { offset -> jumpTo(offset.y) },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        val track = (trackHeight * (1f - thumbRatio)).coerceAtLeast(1f)
                        state.dispatchRawDelta(dragAmount.y * maxScroll / track)
                    },
                )
            },
    ) {
        val barWidth = size.width / 2f
        val left = (size.width - barWidth) / 2f
        val thumbHeight = (size.height * thumbRatio).coerceAtLeast(minThumbHeight.toPx())
        val top = (size.height - thumbHeight) * (scrollPx / maxScroll)
        val radius = CornerRadius(barWidth / 2f)
        drawRoundRect(
            color = trackColor,
            topLeft = Offset(left, 0f),
            size = Size(barWidth, size.height),
            cornerRadius = radius,
        )
        drawRoundRect(
            color = thumbColor,
            topLeft = Offset(left, top),
            size = Size(barWidth, thumbHeight),
            cornerRadius = radius,
        )
    }
}

@Composable
private fun SelectDialogItem(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    SheetButton(
        text = text,
        selected = selected,
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
    )
}
