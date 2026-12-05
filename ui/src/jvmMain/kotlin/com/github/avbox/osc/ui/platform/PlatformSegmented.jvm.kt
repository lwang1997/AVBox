package com.github.avbox.osc.ui.platform

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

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
                // material3 1.13 的 SegmentedButton 已改成 icon / label 两个独立槽位；
                // 以前把「图标+文字」一股脑塞给尾随 lambda，会被当成 label 槽里叠放的多个节点。
                icon = {
                    val vector = option.icon
                    val painter = option.iconPainter
                    when {
                        vector != null -> Icon(imageVector = vector, contentDescription = null)
                        painter != null -> Icon(painter = painter, contentDescription = null)
                    }
                },
                label = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            text = option.label,
                            style = MaterialTheme.typography.labelLarge,
                            overflow = TextOverflow.Ellipsis,
                            maxLines = 1,
                        )
                        option.badge?.let { badge ->
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = badge,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                    }
                },
            )
        }
    }
}
