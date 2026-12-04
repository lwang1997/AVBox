package com.github.avbox.osc.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import com.github.avbox.osc.ui.platform.PlatformSegmentedButton
import com.github.avbox.osc.ui.platform.SegmentOption
import com.github.avbox.osc.ui.platform.SegmentStyle

// 历史命名兼容：调用点继续写 CapsuleSegmentedButton / SegmentOption / SegmentStyle，
// 真正实现按平台分派到 PlatformSegmentedButton（Android=Expressive，桌面=Material3）。
typealias SegmentOption<T> = com.github.avbox.osc.ui.platform.SegmentOption<T>
typealias SegmentStyle = com.github.avbox.osc.ui.platform.SegmentStyle

@Composable
fun <T> CapsuleSegmentedButton(
    options: List<SegmentOption<T>>,
    selectedValue: T,
    onOptionSelected: (T) -> Unit,
    modifier: Modifier = Modifier,
    style: SegmentStyle = SegmentStyle.Connected,
    containerColor: Color = Color.Unspecified,
    pressMorph: Boolean = false,
    stableShape: Boolean = false,
    allowUnselected: Boolean = false,
    segmentHeight: Dp? = null,
) {
    PlatformSegmentedButton(
        options = options,
        selectedValue = selectedValue,
        onOptionSelected = onOptionSelected,
        modifier = modifier,
        style = style,
        containerColor = containerColor,
        pressMorph = pressMorph,
        stableShape = stableShape,
        allowUnselected = allowUnselected,
        segmentHeight = segmentHeight,
    )
}
