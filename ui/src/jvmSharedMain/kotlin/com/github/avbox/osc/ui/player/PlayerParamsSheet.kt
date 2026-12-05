package com.github.avbox.osc.ui.player

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.player.state.ParamsChoice
import com.github.avbox.osc.player.state.ParamsSheetState
import com.github.avbox.osc.player.state.ParamsTab
import com.github.avbox.osc.player.state.PlaybackSettingsState
import com.github.avbox.osc.ui.components.AVBoxBottomSheet
import com.github.avbox.osc.ui.components.CapsuleSegmentedButton
import com.github.avbox.osc.ui.components.LocalSheetDismissThen
import com.github.avbox.osc.ui.components.SegmentOption
import com.github.avbox.osc.ui.components.SegmentStyle
import kotlin.math.roundToInt
import com.github.avbox.ui.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource

private val ParamsCardShape = RoundedCornerShape(16.dp)

private val ParamsPillShape = RoundedCornerShape(12.dp)

private val ParamsBadgeShape = RoundedCornerShape(10.dp)

@Composable
fun PlayerParamsSheet(
    sheet: ParamsSheetState,
    decodeChoice: ParamsChoice,
    tab: ParamsTab,
    onTabSelected: (ParamsTab) -> Unit,
    osdVisible: Boolean,
    onToggleOsd: () -> Unit,
    slideFromEnd: Boolean,
    onDismiss: () -> Unit,
    /** END 变体的最大宽度；桌面按播放器缩放比例传入，手机保持默认由通用上限决定。 */
    panelMaxWidth: androidx.compose.ui.unit.Dp? = null,
) {
    AVBoxBottomSheet(
        onDismissRequest = onDismiss,
        slideFromEnd = slideFromEnd,
        panelMaxWidth = panelMaxWidth,
        title = stringResource(Res.string.player_menu_more),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(
                    start = playerDim(30f),
                    end = playerDim(30f),
                    bottom = playerDim(30f),
                ),
        ) {
            CapsuleSegmentedButton(
                options = listOf(
                    SegmentOption(
                        label = stringResource(Res.string.player_menu_params),
                        value = ParamsTab.Playback,
                        iconPainter = painterResource(Res.drawable.player_ic_params_playback),
                    ),
                    SegmentOption(
                        label = stringResource(Res.string.player_menu_picture),
                        value = ParamsTab.Picture,
                        iconPainter = painterResource(Res.drawable.player_ic_params_picture),
                    ),
                ),
                selectedValue = tab,
                onOptionSelected = onTabSelected,
                modifier = Modifier.fillMaxWidth(),
                style = SegmentStyle.Separated,
                containerColor = MaterialTheme.colorScheme.surfaceBright,
                pressMorph = true,
            )
            Spacer(Modifier.height(playerDim(20f)))
            when (tab) {
                ParamsTab.Playback -> PlaybackParams(sheet, decodeChoice, osdVisible, onToggleOsd, onDismiss)
                ParamsTab.Picture -> PictureParams(sheet.picture)
            }
        }
    }
}

@Composable
private fun PlaybackParams(
    sheet: ParamsSheetState,
    decodeChoice: ParamsChoice,
    osdVisible: Boolean,
    onToggleOsd: () -> Unit,
    onDismiss: () -> Unit,
) {
    val dismissThen = LocalSheetDismissThen.current
    Column(Modifier.fillMaxWidth()) {
        ParamsSection(Res.string.player_params_player, Res.drawable.player_ic_params_player) {
            ParamsChoicePills(sheet.player)
        }
        ParamsSection(Res.string.settings_play_decode, Res.drawable.player_ic_params_decode) {
            ParamsChoicePills(decodeChoice)
        }
        ParamsSliderGroup(Res.string.player_params_speed, sheet.speed, Res.drawable.player_ic_params_speed)
        ParamsSection(Res.string.player_params_time, Res.drawable.player_ic_params_time) {
            ParamsTimeGroup(sheet)
            sheet.onSleepTimer?.let { onSleep ->
                ParamsInnerDivider()
                ParamsActionRow(
                    text = stringResource(Res.string.player_sleep_timer),
                    iconRes = Res.drawable.player_ic_params_time,
                    onClick = {
                        dismissThen {
                            onSleep()
                            onDismiss()
                        }
                    },
                )
            }
        }
        ParamsSection(Res.string.live_group_scale, Res.drawable.player_ic_params_scale) {
            ParamsChoicePills(sheet.scale)
            ParamsInnerDivider()
            ParamsSwitchRow(
                label = stringResource(Res.string.settings_play_mini_progress),
                checked = PlaybackSettingsState.config.miniProgress,
                onCheckedChange = { PlaybackSettingsState.miniProgress = it },
            )
        }
        ParamsCard {
            ParamsSwitchRow(
                label = stringResource(Res.string.player_info),
                iconRes = Res.drawable.ic_settings_about,
                checked = osdVisible,
                onCheckedChange = { onToggleOsd() },
            )
            sheet.onSearchDanmu?.let { onSearch ->
                ParamsInnerDivider()
                ParamsActionRow(
                    text = stringResource(Res.string.player_menu_line_danmu),
                    iconRes = Res.drawable.player_ic_menu_danmu,
                    onClick = {
                        dismissThen {
                            onSearch()
                            onDismiss()
                        }
                    },
                )
            }
            sheet.onDownloadClicked?.let { onDownload ->
                ParamsInnerDivider()
                ParamsActionRow(
                    text = stringResource(Res.string.player_download_current),
                    iconRes = Res.drawable.ic_download,
                    onClick = {
                        dismissThen {
                            onDownload()
                            onDismiss()
                        }
                    },
                )
            }
        }
    }
}

@Composable
fun ParamsSection(
    titleRes: StringResource,
    iconRes: DrawableResource? = null,
    valueText: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    ParamsCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (iconRes != null) {
                Box(
                    modifier = Modifier
                        .size(playerDim(30f))
                        .clip(ParamsBadgeShape)
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(iconRes),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(playerDim(20f)),
                    )
                }
                Spacer(Modifier.width(playerDim(12f)))
            }
            Text(
                text = stringResource(titleRes),
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = playerTextSize(22f),
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            valueText?.let {
                Text(
                    text = it,
                    color = MaterialTheme.colorScheme.primary,
                    fontSize = playerTextSize(20f),
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.height(playerDim(15f)))
        content()
    }
}

@Composable
fun ParamsCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(ParamsCardShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                shape = ParamsCardShape,
            )
            .padding(
                horizontal = playerDim(20f),
                vertical = playerDim(15f),
            ),
        content = content,
    )
    Spacer(Modifier.height(playerDim(15f)))
}

@Composable
fun ParamsPill(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    iconRes: DrawableResource? = null,
) {
    val container by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            Color.Transparent
        },
        label = "paramsPillContainer",
    )
    val contentColor by animateColorAsState(
        targetValue = if (selected) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onSurface
        },
        label = "paramsPillContent",
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) {
            Color.Transparent
        } else {
            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
        },
        label = "paramsPillBorder",
    )
    Row(
        modifier = modifier
            .clip(ParamsPillShape)
            .background(container)
            .border(1.dp, borderColor, ParamsPillShape)
            .pointerInput(onClick) {
                detectTapGestures(onTap = { onClick() })
            }
            .height(playerDim(40f))
            .padding(horizontal = playerDim(15f)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (iconRes != null) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(playerDim(20f)),
            )
            Spacer(Modifier.width(playerDim(8f)))
        }
        Text(
            text = text,
            color = contentColor,
            fontSize = playerTextSize(20f),
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ParamsChoicePills(choice: ParamsChoice) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(playerDim(10f)),
        verticalArrangement = Arrangement.spacedBy(playerDim(10f)),
    ) {
        choice.options.forEachIndexed { index, option ->
            ParamsPill(
                text = option,
                selected = index == choice.selected,
                onClick = { choice.onSelect(index) },
            )
        }
    }
}

@Composable
fun ParamsSwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    iconRes: DrawableResource? = null,
    valueText: String? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = playerDim(50f))
            .pointerInput(checked, onCheckedChange) {
                detectTapGestures(onTap = { onCheckedChange(!checked) })
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (iconRes != null) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(playerDim(24f)),
            )
        } else {
            Spacer(Modifier.width(playerDim(24f)))
        }
        Spacer(Modifier.width(playerDim(12f)))
        Text(
            text = label,
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = playerTextSize(22f),
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        valueText?.let {
            Text(
                text = it,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = playerTextSize(20f),
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                modifier = Modifier.padding(end = playerDim(12f)),
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
fun ParamsActionRow(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    iconRes: DrawableResource? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = playerDim(50f))
            .pointerInput(onClick) {
                detectTapGestures(onTap = { onClick() })
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (iconRes != null) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(playerDim(24f)),
            )
        } else {
            Spacer(Modifier.width(playerDim(24f)))
        }
        Spacer(Modifier.width(playerDim(12f)))
        Text(
            text = text,
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = playerTextSize(22f),
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(playerDim(24f)),
        )
    }
}

@Composable
fun ParamsInnerDivider() {
    Spacer(Modifier.height(playerDim(5f)))
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
    Spacer(Modifier.height(playerDim(5f)))
}

@Composable
fun ParamsSubHeader(label: String, valueText: String? = null) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = playerTextSize(20f),
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        valueText?.let {
            Text(
                text = it,
                color = MaterialTheme.colorScheme.primary,
                fontSize = playerTextSize(20f),
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
        }
    }
    Spacer(Modifier.height(playerDim(8f)))
}

@Composable
private fun ParamsSliderGroup(
    labelRes: StringResource,
    choice: ParamsChoice,
    iconRes: DrawableResource? = null,
) {
    var index by remember(choice) { mutableFloatStateOf(choice.selected.toFloat()) }
    val stop = index.roundToInt().coerceIn(choice.options.indices)
    ParamsSection(labelRes, iconRes, valueText = choice.options[stop]) {
        Slider(
            value = index,
            onValueChange = { index = it },
            onValueChangeFinished = { choice.onSelect(index.roundToInt().coerceIn(choice.options.indices)) },
            valueRange = 0f..(choice.options.size - 1).toFloat(),
            steps = choice.options.size - 2,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun ParamsTimeGroup(sheet: ParamsSheetState) {
    val startActive = sheet.timeStartText.isNotEmpty()
    val endActive = sheet.timeEndText.isNotEmpty()
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(playerDim(10f)),
    ) {
        ParamsPill(
            text = timeMarkText(sheet.timeStartText, Res.string.player_time_start, Res.string.player_params_set_start),
            selected = startActive,
            onClick = sheet.onSetTimeStart,
            iconRes = Res.drawable.player_ic_params_time_start,
            modifier = Modifier.weight(1f),
        )
        ParamsPill(
            text = timeMarkText(sheet.timeEndText, Res.string.player_time_end, Res.string.player_params_set_end),
            selected = endActive,
            onClick = sheet.onSetTimeEnd,
            iconRes = Res.drawable.player_ic_params_time_end,
            modifier = Modifier.weight(1f),
        )
        ParamsPill(
            text = stringResource(Res.string.common_clear),
            selected = false,
            onClick = sheet.onResetTime,
            iconRes = Res.drawable.ic_delete,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun timeMarkText(time: String, labelRes: StringResource, setRes: StringResource): String =
    if (time.isEmpty()) stringResource(setRes) else "${stringResource(labelRes)} $time"
