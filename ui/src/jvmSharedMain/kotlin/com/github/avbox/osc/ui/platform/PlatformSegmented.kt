package com.github.avbox.osc.ui.platform

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp

/** 分段控件的排布方式。 */
enum class SegmentStyle { Connected, Track, Separated }

/** 一个分段：文字 + 值，可选前置图标与角标。 */
data class SegmentOption<T>(
    val label: String,
    val value: T,
    val icon: ImageVector? = null,
    val iconPainter: Painter? = null,
    val badge: String? = null,
)

/**
 * 分段选择器（胶囊/Track/Separated 三种排布）。
 *
 * Android 用 Expressive 的 `ToggleButton` + connected shapes，桌面用 Material3 稳定版的
 * `SingleChoiceSegmentedButtonRow`；两边对外只暴露这一个入口。
 */
@Composable
expect fun <T> PlatformSegmentedButton(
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
)

/** 未指定容器色时的默认值（与 Material3 的分段控件一致）。 */
@Composable
internal fun segmentContainerColor(color: Color): Color =
    if (color == Color.Unspecified) MaterialTheme.colorScheme.surfaceContainer else color
