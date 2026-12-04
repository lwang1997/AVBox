package com.github.avbox.osc.ui.player

import android.content.res.Configuration
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.R
import com.github.avbox.osc.player.state.PlayerActions
import com.github.avbox.osc.player.state.PlayerUiState
import com.github.avbox.ui.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import org.jetbrains.compose.resources.DrawableResource

private val TopBarLineHeight = 36.dp

private val PreviewTopPadding = 4.dp

private val FullscreenTopPadding = 12.dp

private val TopBarSysInfoMinHeight = 16.dp

private val TopBarBatteryIconSize = 16.dp

internal val TopBarActionSize = 42.dp

internal val TopBarActionIconSize = 28.dp

/*
 * 右上角这组图标同样按「墨迹占比」标定，而不是统一给一个 iconSize：
 * 有的宽扁（投屏/字幕 83%×66.7%）、有的窄高（音轨/画质 66.7%×83.3%），
 * 同一个尺寸画出来高度能差 25%（真机实测 66px vs 82px）。
 *
 * 注意别按「墨迹高度归一」给窄高图标降系数：音轨/画质只有 66.7% 宽，等高后宽度只剩 51px，
 * 比投屏的 79px 窄 35%，真机上看着就是「明显小一圈」（已试过 0.77，被否）。
 * 现在按「接近原始尺寸 + 高度略收」取值：宽扁类 0.96~0.97、窄高类 0.96、画中画 0.92。
 * 换图标或调大小只改这里，不用逐个按钮传尺寸。
 */
private val ActionIconScale: Map<DrawableResource, Float> = mapOf(
    Res.drawable.ic_detail_cast to 0.97f,          // 墨迹 83.3% × 66.7%
    Res.drawable.player_ic_menu_subtitle to 0.97f, // 同上
    Res.drawable.player_ic_menu_danmu to 0.90f,    // 83.3% × 77.1%
    Res.drawable.player_ic_menu_audio to 0.96f,    // 66.7% × 83.3%（窄高，不能按高度归一）
    Res.drawable.player_ic_menu_video to 0.96f,    // 同上
    Res.drawable.player_ic_pip to 0.92f,           // 75% × 75%
)

private fun actionIconSize(iconRes: DrawableResource, base: Dp): Dp =
    base * (ActionIconScale[iconRes] ?: 1f)

@Composable
internal fun PlayerActionIcons(
    actions: PlayerActions,
    modifier: Modifier = Modifier,
    size: Dp = playerDim(R.dimen.vs_60),
    iconSize: Dp = playerDim(R.dimen.vs_40),
    spread: Boolean = false,
) {
    Row(
        modifier,
        horizontalArrangement = if (spread) Arrangement.Start else Arrangement.spacedBy(playerDim(R.dimen.vs_8)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlayerActionIconButton(
            iconRes = Res.drawable.ic_detail_cast,
            contentDescription = stringResource(Res.string.common_cast),
            box = size,
            iconSize = iconSize,
            expand = spread,
            onClick = actions::onCastClicked,
        )
        PlayerActionIconButton(
            iconRes = Res.drawable.player_ic_menu_subtitle,
            contentDescription = stringResource(Res.string.player_menu_subtitle),
            box = size,
            iconSize = iconSize,
            expand = spread,
            onClick = actions::onSubtitleClicked,
            onLongClick = actions::onSubtitleLongClicked,
        )
        PlayerActionIconButton(
            iconRes = Res.drawable.player_ic_menu_danmu,
            contentDescription = stringResource(Res.string.player_menu_danmu),
            box = size,
            iconSize = iconSize,
            expand = spread,
            onClick = actions::onDanmuSettingClicked,
            onLongClick = actions::onDanmuSettingLongClicked,
        )
        PlayerActionIconButton(
            iconRes = Res.drawable.player_ic_menu_audio,
            contentDescription = stringResource(Res.string.player_menu_audio_track),
            box = size,
            iconSize = iconSize,
            expand = spread,
            onClick = actions::onAudioTrackClicked,
        )
        PlayerActionIconButton(
            iconRes = Res.drawable.player_ic_menu_video,
            contentDescription = stringResource(Res.string.player_menu_video_track),
            box = size,
            iconSize = iconSize,
            expand = spread,
            onClick = actions::onVideoTrackClicked,
        )
        PlayerActionIconButton(
            iconRes = Res.drawable.player_ic_pip,
            contentDescription = stringResource(Res.string.player_picture_in_picture),
            box = size,
            iconSize = iconSize,
            expand = spread,
            onClick = actions::onPictureInPictureClicked,
        )
    }
}

@Composable
private fun RowScope.PlayerActionIconButton(
    iconRes: DrawableResource,
    contentDescription: String,
    box: Dp,
    iconSize: Dp,
    expand: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
) {
    Box(
        if (expand) Modifier.weight(1f).height(box) else Modifier.size(box),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painter = painterResource(iconRes),
            contentDescription = contentDescription,
            modifier = Modifier
                .size(actionIconSize(iconRes, iconSize))
                .playerPressEffect(onTap = onClick, onLongClick = onLongClick),
        )
    }
}

internal const val TOP_BAR_ROOT_TAG = "playerTopBarRoot"

internal const val TOP_BAR_BACK_TAG = "playerTopBarBack"

@Composable
fun PlayerTopBar(state: PlayerUiState, actions: PlayerActions) {
    val configuration = LocalConfiguration.current
    val showActionsInTopBar = configuration.orientation != Configuration.ORIENTATION_PORTRAIT
    val rightVisible = state.topRightVisible && !state.previewMode
    val edge = playerEdgePadding()
    val topPad = if (state.previewMode) PreviewTopPadding else FullscreenTopPadding
    val batteryIconSize = if (configuration.smallestScreenWidthDp >= 600) {
        playerDim(R.dimen.vs_24)
    } else {
        TopBarBatteryIconSize
    }
    val density = LocalDensity.current
    val topInset = if (LocalConfiguration.current.screenWidthDp >= 600) {
        WindowInsets.displayCutout
    } else {
        WindowInsets.safeDrawing
    }
    val topInsetPx = topInset.getTop(density)
    var barTopPx by remember { mutableStateOf(Float.NaN) }
    val extraTop = if (barTopPx.isNaN()) {
        0.dp
    } else {
        with(density) { (topInsetPx - barTopPx).coerceIn(0f, topInsetPx.toFloat()).toDp() }
    }
    Box(
        Modifier
            .fillMaxWidth()
            .testTag(TOP_BAR_ROOT_TAG)
            .onGloballyPositioned {
                barTopPx = it.positionInWindow().y
            }
    ) {
        Box {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(playerDim(R.dimen.vs_140))
                        .background(
                            Brush.verticalGradient(
                                0f to Color.Black.copy(alpha = 0.65f),
                                0.45f to Color.Black.copy(alpha = 0.28f),
                                1f to Color.Transparent,
                            )
                        )
                )
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(
                            start = edge,
                            end = edge,
                            top = topPad + extraTop,
                            bottom = playerDim(R.dimen.vs_5),
                        ),
                    verticalAlignment = Alignment.Top,
                ) {
                    if (state.topLeftVisible) {
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier
                                .size(TopBarLineHeight)
                                .playerPressEffect(onTap = { actions.onBackClicked() }),
                            contentAlignment = Alignment.Center,
                        ) {
                            Image(
                                painter = painterResource(Res.drawable.player_ic_close),
                                contentDescription = stringResource(Res.string.common_back),
                                modifier = Modifier
                                    .size(30.dp)
                                    .testTag(TOP_BAR_BACK_TAG),
                            )
                        }
                        Column(
                            modifier = Modifier.padding(start = playerDim(R.dimen.vs_10)),
                        ) {
                            Text(
                                text = state.title,
                                color = Color.White,
                                fontSize = playerTextSize(R.dimen.ts_26),
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val sizeLine = if (state.videoQuality.isBlank()) {
                                state.videoSize
                            } else {
                                state.videoSize + " · " + state.videoQuality
                            }
                            if (sizeLine.isNotBlank()) {
                                Text(
                                    text = sizeLine,
                                    color = Color.White.copy(alpha = 0.72f),
                                    fontSize = playerTextSize(R.dimen.ts_18),
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(top = 2.dp),
                                )
                            }
                        }
                    }
                } else {
                    Spacer(Modifier.weight(1f))
                }
                if (rightVisible) {
                    Column(horizontalAlignment = Alignment.End) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.heightIn(min = TopBarSysInfoMinHeight),
                        ) {
                            if (state.batteryPercent in 0..100) {
                                Text(
                                    text = "${state.batteryPercent}%",
                                    color = Color.White,
                                    fontSize = playerTextSize(R.dimen.ts_18),
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                )
                                Image(
                                    painter = painterResource(batteryIcon(state)),
                                    contentDescription = null,
                                    modifier = Modifier
                                        .padding(start = 4.dp, end = playerDim(R.dimen.vs_10))
                                        .size(batteryIconSize),
                                )
                            }
                            Text(
                                text = state.sysTime,
                                color = Color.White,
                                fontSize = playerTextSize(R.dimen.ts_18),
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                            )
                        }
                        if (showActionsInTopBar) {
                            PlayerActionIcons(actions = actions)
                        }
                    }
                }
            }
        }
    }
}

private fun batteryIcon(state: PlayerUiState): DrawableResource = when {
    state.batteryCharging -> Res.drawable.ic_battery_charging
    state.batteryPercent <= 16 -> Res.drawable.ic_battery_1
    state.batteryPercent <= 33 -> Res.drawable.ic_battery_2
    state.batteryPercent <= 50 -> Res.drawable.ic_battery_3
    state.batteryPercent <= 66 -> Res.drawable.ic_battery_4
    state.batteryPercent <= 83 -> Res.drawable.ic_battery_5
    else -> Res.drawable.ic_battery_6
}
