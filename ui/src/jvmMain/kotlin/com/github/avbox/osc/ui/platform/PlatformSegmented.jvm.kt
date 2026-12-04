package com.github.avbox.osc.ui.platform

import androidx.compose.foundation.layout.height
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp

/**
 * 桌面端分段控件：Material3 稳定版的三段式选择器。
 *
 * 没有 Expressive 的按下形变与 Track 排布，`Track` 退化成同一条 segmented row
 * （视觉差异可接受，交互语义一致）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
actual fun <T> PlatformSegmentedButton(
    options: List<SegmentOption<T>>,
    selectedValue: T,
    onOptionSelected: (T) -> Unit,
    modifier: Modifier,
    style: SegmentStyle,
    containerColor: Color,
    pressMorph: Boolean,
    stableShape: Boolean,
    allowUnselected: Boolean,
    segmentHeight: Dp?,
) {
    val matchedIndex = options.indexOfFirst { it.value == selectedValue }
    val selectedIndex = when {
        matchedIndex >= 0 -> matchedIndex
        allowUnselected -> -1
        else -> 0
    }

    SingleChoiceSegmentedButtonRow(
        modifier = if (segmentHeight != null) modifier.height(segmentHeight) else modifier,
    ) {
        options.forEachIndexed { index, option ->
            SegmentedButton(
                selected = selectedIndex == index,
                onClick = { onOptionSelected(option.value) },
                shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                colors = SegmentedButtonDefaults.colors(
                    activeContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                    inactiveContainerColor = segmentContainerColor(containerColor),
                ),
            ) {
                if (option.icon != null) {
                    Icon(imageVector = option.icon, contentDescription = null)
                } else if (option.iconPainter != null) {
                    Icon(painter = option.iconPainter, contentDescription = null)
                }
                Text(
                    text = option.label,
                    style = MaterialTheme.typography.labelLarge,
                    overflow = TextOverflow.Ellipsis,
                    maxLines = 1,
                )
                option.badge?.let { badge ->
                    Text(
                        text = badge,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
