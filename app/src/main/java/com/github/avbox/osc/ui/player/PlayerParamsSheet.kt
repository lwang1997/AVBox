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
import com.github.avbox.osc.R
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
internal fun PlayerParamsSheet(
    sheet: ParamsSheetState,
    decodeChoice: ParamsChoice,
    tab: ParamsTab,
    onTabSelected: (ParamsTab) -> Unit,
    osdVisible: Boolean,
    onToggleOsd: () -> Unit,
    slideFromEnd: Boolean,
    onDismiss: () -> Unit,
) {
    AVBoxBottomSheet(
        onDismissRequest = onDismiss,
        slideFromEnd = slideFromEnd,
        title = stringResource(Res.string.player_menu_more),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(
                    start = playerDim(R.dimen.vs_30),
                    end = playerDim(R.dimen.vs_30),
                    bottom = playerDim(R.dimen.vs_30),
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
            Spacer(Modifier.height(playerDim(R.dimen.vs_20)))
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
internal fun ParamsSection(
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
                        .size(playerDim(R.dimen.vs_30))
                        .clip(ParamsBadgeShape)
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(iconRes),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(playerDim(R.dimen.vs_20)),
                    )
                }
                Spacer(Modifier.width(playerDim(R.dimen.vs_12)))
            }
            Text(
                text = stringResource(titleRes),
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = playerTextSize(R.dimen.ts_22),
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            valueText?.let {
                Text(
                    text = it,
                    color = MaterialTheme.colorScheme.primary,
                    fontSize = playerTextSize(R.dimen.ts_20),
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.height(playerDim(R.dimen.vs_15)))
        content()
    }
}

@Composable
internal fun ParamsCard(content: @Composable ColumnScope.() -> Unit) {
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
                horizontal = playerDim(R.dimen.vs_20),
                vertical = playerDim(R.dimen.vs_15),
            ),
        content = content,
    )
    Spacer(Modifier.height(playerDim(R.dimen.vs_15)))
}

@Composable
internal fun ParamsPill(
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
            .height(playerDim(R.dimen.vs_40))
            .padding(horizontal = playerDim(R.dimen.vs_15)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (iconRes != null) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(playerDim(R.dimen.vs_20)),
            )
            Spacer(Modifier.width(playerDim(R.dimen.vs_8)))
        }
        Text(
            text = text,
            color = contentColor,
            fontSize = playerTextSize(R.dimen.ts_20),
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
        horizontalArrangement = Arrangement.spacedBy(playerDim(R.dimen.vs_10)),
        verticalArrangement = Arrangement.spacedBy(playerDim(R.dimen.vs_10)),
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
internal fun ParamsSwitchRow(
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
            .heightIn(min = playerDim(R.dimen.vs_50))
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
                modifier = Modifier.size(playerDim(R.dimen.vs_24)),
            )
        } else {
            Spacer(Modifier.width(playerDim(R.dimen.vs_24)))
        }
        Spacer(Modifier.width(playerDim(R.dimen.vs_12)))
        Text(
            text = label,
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = playerTextSize(R.dimen.ts_22),
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        valueText?.let {
            Text(
                text = it,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = playerTextSize(R.dimen.ts_20),
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                modifier = Modifier.padding(end = playerDim(R.dimen.vs_12)),
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
internal fun ParamsActionRow(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    iconRes: DrawableResource? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = playerDim(R.dimen.vs_50))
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
                modifier = Modifier.size(playerDim(R.dimen.vs_24)),
            )
        } else {
            Spacer(Modifier.width(playerDim(R.dimen.vs_24)))
        }
        Spacer(Modifier.width(playerDim(R.dimen.vs_12)))
        Text(
            text = text,
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = playerTextSize(R.dimen.ts_22),
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(playerDim(R.dimen.vs_24)),
        )
    }
}

@Composable
internal fun ParamsInnerDivider() {
    Spacer(Modifier.height(playerDim(R.dimen.vs_5)))
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
    Spacer(Modifier.height(playerDim(R.dimen.vs_5)))
}

@Composable
internal fun ParamsSubHeader(label: String, valueText: String? = null) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = playerTextSize(R.dimen.ts_20),
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        valueText?.let {
            Text(
                text = it,
                color = MaterialTheme.colorScheme.primary,
                fontSize = playerTextSize(R.dimen.ts_20),
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
        }
    }
    Spacer(Modifier.height(playerDim(R.dimen.vs_8)))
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
        horizontalArrangement = Arrangement.spacedBy(playerDim(R.dimen.vs_10)),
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
