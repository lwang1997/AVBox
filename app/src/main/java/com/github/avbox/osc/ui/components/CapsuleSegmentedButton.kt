package com.github.avbox.osc.ui.components

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.ToggleButtonShapes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.material3.ButtonShapes

enum class SegmentStyle { Connected, Track, Separated }

private val TrackShape = RoundedCornerShape(percent = 50)

private val CapsuleToggleShapes = ToggleButtonShapes(
    shape = TrackShape,
    pressedShape = TrackShape,
    checkedShape = TrackShape,
)

/** 胶囊 ↔ 方角：按下时圆角从 50% 收到 8dp（Expressive 的"形变"语言） */
internal val MorphPressCornerRadius = 8.dp

internal val PressMorphButtonShapes = ButtonShapes(
    shape = RoundedCornerShape(percent = 50),
    pressedShape = RoundedCornerShape(MorphPressCornerRadius),
)

private val PressMorphCapsuleShapes = ToggleButtonShapes(
    shape = TrackShape,
    pressedShape = RoundedCornerShape(MorphPressCornerRadius),
    checkedShape = TrackShape,
)

private val TrackPadding = 4.dp

private val TrackSegmentSpacing = 4.dp

private val TrackContentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp)

private val SeparatedSegmentSpacing = 8.dp

private val SeparatedContentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)

data class SegmentOption<T>(
    val label: String,
    val value: T,
    val icon: ImageVector? = null,
    val iconPainter: Painter? = null,
    val badge: String? = null,
)

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun <T> CapsuleSegmentedButton(
    options: List<SegmentOption<T>>,
    selectedValue: T,
    onOptionSelected: (T) -> Unit,
    modifier: Modifier = Modifier,
    style: SegmentStyle = SegmentStyle.Connected,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainer,
    pressMorph: Boolean = false,
    /** 选中态只换颜色、保持与未选中相同的形状（Connected 下避免变成药丸凸起）。 */
    stableShape: Boolean = false,
    /**
     * `selectedValue` 不在 [options] 里时允许"一个都不选中"。
     * 默认 false（维持旧行为：落回第一段高亮）；只有"选项之外还有第三态"的场景才该打开。
     */
    allowUnselected: Boolean = false,
    /**
     * 每段固定高度；`null` = 沿用 ToggleButton 自身高度（由内容撑开）。
     * 同一页面里有两组分段控件时（一组带图标、一组纯文字）显式传同一个值，
     * 否则带图标的那组会被 24dp 图标顶高、与纯文字组高度不等。
     */
    segmentHeight: Dp? = null,
) {
    val matchedIndex = options.indexOfFirst { it.value == selectedValue }
    val selectedIndex = when {
        matchedIndex >= 0 -> matchedIndex
        allowUnselected -> -1
        else -> 0
    }

    if (style == SegmentStyle.Track) {
        Surface(
            modifier = modifier,
            shape = TrackShape,
            color = containerColor,
        ) {
            Row(
                modifier = Modifier.padding(TrackPadding),
                horizontalArrangement = Arrangement.spacedBy(TrackSegmentSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                options.forEachIndexed { index, option ->
                    CapsuleToggleButton(
                        option = option,
                        checked = selectedIndex == index,
                        onCheckedChange = { onOptionSelected(option.value) },
                        index = index,
                        count = options.size,
                        style = style,
                        pressMorph = pressMorph,
                        modifier = Modifier.weight(1f),
                        segmentHeight = segmentHeight,
                    )
                }
            }
        }
        return
    }

    if (style == SegmentStyle.Separated) {
        Row(
            modifier = modifier,
            horizontalArrangement = Arrangement.spacedBy(SeparatedSegmentSpacing),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            options.forEachIndexed { index, option ->
                CapsuleToggleButton(
                    option = option,
                    checked = selectedIndex == index,
                    onCheckedChange = { onOptionSelected(option.value) },
                    index = index,
                    count = options.size,
                    style = style,
                    containerColor = containerColor,
                    pressMorph = pressMorph,
                    modifier = Modifier.weight(1f),
                    segmentHeight = segmentHeight,
                )
            }
        }
        return
    }

    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEachIndexed { index, option ->
            CapsuleToggleButton(
                option = option,
                checked = selectedIndex == index,
                onCheckedChange = { onOptionSelected(option.value) },
                index = index,
                count = options.size,
                style = style,
                containerColor = containerColor,
                pressMorph = pressMorph,
                stableShape = stableShape,
                segmentHeight = segmentHeight,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun <T> CapsuleToggleButton(
    option: SegmentOption<T>,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    index: Int,
    count: Int,
    style: SegmentStyle,
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerHighest,
    pressMorph: Boolean = false,
    stableShape: Boolean = false,
    segmentHeight: Dp? = null,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.94f else 1f,
        animationSpec = spring(dampingRatio = 0.45f, stiffness = Spring.StiffnessMediumLow),
        label = "capsuleScale",
    )

    val segmentModifier = modifier
        .semantics { role = Role.RadioButton }
        .scale(scale)
        .then(if (segmentHeight != null) Modifier.height(segmentHeight) else Modifier)

    if (style == SegmentStyle.Track) {
        ToggleButton(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = segmentModifier,
            shapes = if (pressMorph) PressMorphCapsuleShapes else CapsuleToggleShapes,
            colors = ToggleButtonDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceBright),
            elevation = null,
            contentPadding = TrackContentPadding,
            interactionSource = interactionSource,
        ) {
            SegmentContent(option, MaterialTheme.typography.labelSmall)
        }
    } else if (style == SegmentStyle.Separated) {
        ToggleButton(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = segmentModifier,
            shapes = if (pressMorph) PressMorphCapsuleShapes else CapsuleToggleShapes,
            colors = ToggleButtonDefaults.colors(containerColor = containerColor),
            contentPadding = SeparatedContentPadding,
            interactionSource = interactionSource,
        ) {
            SegmentContent(option, MaterialTheme.typography.bodySmall)
        }
    } else {
        ToggleButton(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = segmentModifier,
            shapes = when {
                stableShape -> {
                    // 选中只换颜色：三态统一用未选中形状，避免药丸凸起。
                    val base = when (index) {
                        0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                        count - 1 -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                        else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                    }
                    ToggleButtonShapes(shape = base.shape, pressedShape = base.shape, checkedShape = base.shape)
                }
                pressMorph -> {
                    val base = when (index) {
                        0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                        count - 1 -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                        else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                    }
                    ToggleButtonShapes(
                        shape = base.shape,
                        pressedShape = RoundedCornerShape(MorphPressCornerRadius),
                        checkedShape = base.checkedShape,
                    )
                }
                else -> when (index) {
                    0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                    count - 1 -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                }
            },
            colors = ToggleButtonDefaults.colors(containerColor = containerColor),
            interactionSource = interactionSource,
        ) {
            SegmentContent(option, MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun <T> SegmentContent(option: SegmentOption<T>, badgeStyle: TextStyle) {
    if (option.icon != null) {
        Icon(imageVector = option.icon, contentDescription = null)
        Spacer(Modifier.size(ToggleButtonDefaults.IconSpacing))
    } else if (option.iconPainter != null) {
        Icon(painter = option.iconPainter, contentDescription = null)
        Spacer(Modifier.size(ToggleButtonDefaults.IconSpacing))
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(text = option.label, overflow = TextOverflow.Ellipsis, maxLines = 1)
        option.badge?.let { badge ->
            Text(
                text = badge,
                style = badgeStyle,
                color = LocalContentColor.current.copy(alpha = 0.75f),
                overflow = TextOverflow.Ellipsis,
                maxLines = 1,
            )
        }
    }
}
