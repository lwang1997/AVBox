@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package com.github.avbox.osc.ui.player

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.R
import com.github.avbox.osc.player.state.IntroSkipPromptKind
import com.github.avbox.osc.player.state.LockVisibility
import com.github.avbox.osc.player.state.PlayerActions
import com.github.avbox.osc.player.state.PlayerUiState
import java.util.Locale
import com.github.avbox.ui.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import org.jetbrains.compose.resources.DrawableResource

private val PillShape = RoundedCornerShape(50)
private const val NET_SPEED_CENTER_DELAY_MS = 300L

@Composable
private fun HintPill(modifier: Modifier, content: @Composable RowScope.() -> Unit) {
    Row(
        modifier
            .shadow(4.dp, PillShape)
            .background(Color.Black.copy(alpha = OVERLAY_PILL_ALPHA), PillShape)
            .padding(horizontal = playerDim(R.dimen.vs_20), vertical = playerDim(R.dimen.vs_5)),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

@Composable
private fun HintPillLayer(content: @Composable RowScope.() -> Unit) {
    Box(Modifier.fillMaxSize()) {
        HintPill(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .offset(y = playerDim(R.dimen.vs_60)),
            content = content,
        )
    }
}

@Composable
fun PlayerTipLayer(state: PlayerUiState) {
    if (!state.tipVisible) return
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (state.tipLoading) {
                ContainedLoadingIndicator(
                    containerColor = Color.White.copy(alpha = 0.2f),
                    indicatorColor = Color.White,
                )
            } else {
                Icon(
                    painter = painterResource(Res.drawable.ic_warning),
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(48.dp),
                )
            }
            if (state.tipMsg.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                Text(
                    text = state.tipMsg,
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 24.dp),
                )
            }
        }
    }
}

@Composable
fun PlayerSlideHint(state: PlayerUiState) {
    PlayerHintVisibility(visible = state.slideHintVisible) {
        HintPillLayer {
            Image(
                painter = painterResource(
                    if (state.slideHintBrightness) Res.drawable.player_ic_brightness
                    else Res.drawable.player_ic_volume
                ),
                contentDescription = null,
                colorFilter = ColorFilter.tint(Color.White),
                modifier = Modifier.size(playerDim(R.dimen.vs_50)),
            )
            Spacer(Modifier.width(playerDim(R.dimen.vs_20)))
            Text(
                text = state.slideHintText,
                color = Color.White,
                fontSize = playerTextSize(R.dimen.ts_30),
            )
        }
    }
}

@Composable
fun PlayerSeekHint(state: PlayerUiState) {
    PlayerHintVisibility(visible = state.seekHintVisible) {
        HintPillLayer {
            Image(
                painter = painterResource(
                    if (state.seekHintForward) Res.drawable.player_ic_params_time_end
                    else Res.drawable.player_ic_params_time_start
                ),
                contentDescription = null,
                colorFilter = ColorFilter.tint(Color.White),
                modifier = Modifier.size(playerDim(R.dimen.vs_50)),
            )
            Spacer(Modifier.width(playerDim(R.dimen.vs_20)))
            Text(
                text = state.seekHintText,
                color = Color.White,
                fontSize = playerTextSize(R.dimen.ts_30),
            )
        }
    }
}

@Composable
fun PlayerLoadingLayer(state: PlayerUiState) {
    if (!state.loadingVisible) return
    Box(Modifier.fillMaxSize()) {
        CircularProgressIndicator(
            modifier = Modifier
                .align(Alignment.Center)
                .size(playerDim(R.dimen.vs_50)),
            color = Color.White,
        )
        Text(
            text = state.netSpeedTopRight,
            color = Color.White,
            fontSize = playerTextSize(R.dimen.ts_20),
            modifier = Modifier
                .align(Alignment.Center)
                .offset(y = playerDim(R.dimen.vs_50) / 2 + playerDim(R.dimen.vs_10)),
        )
    }
}

@Composable
fun PlayerNetSpeedCenter(state: PlayerUiState) {
    val target = state.netSpeedCenterVisible && !state.tipVisible
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(target) {
        if (!target) {
            visible = false
            return@LaunchedEffect
        }
        kotlinx.coroutines.delay(NET_SPEED_CENTER_DELAY_MS)
        visible = true
    }
    if (!visible) return
    Box(Modifier.fillMaxSize()) {
        Text(
            text = state.netSpeedCenter,
            color = Color.White,
            fontSize = playerTextSize(R.dimen.ts_20),
            modifier = Modifier
                .align(Alignment.Center)
                .offset(y = playerDim(R.dimen.vs_40)),
        )
    }
}

@Composable
fun PlayerSideButtons(state: PlayerUiState, actions: PlayerActions, iconBox: Dp) {
    if (state.lockState == LockVisibility.GONE) return
    val shown = state.lockState == LockVisibility.SHOWN
    val edge = playerEdgePadding()
    val iconSize = iconBox * ICON_TO_BOX_RATIO
    Box(Modifier.fillMaxSize()) {
        SideButton(
            iconRes = Res.drawable.ic_player_rotate,
            contentDescription = stringResource(
                if (state.isPortrait) Res.string.player_rotate_landscape else Res.string.player_rotate_portrait
            ),
            startSide = true,
            edge = edge,
            iconSize = iconSize,
            visible = shown && !state.locked,
            onClick = actions::onRotateClicked,
        )
        SideButton(
            iconRes = if (state.locked) Res.drawable.icon_lock else Res.drawable.icon_unlock,
            contentDescription = stringResource(Res.string.player_lock),
            startSide = false,
            edge = edge,
            iconSize = iconSize,
            visible = shown,
            onClick = actions::onLockClicked,
        )
    }
}

@Composable
private fun BoxScope.SideButton(
    iconRes: DrawableResource,
    contentDescription: String,
    startSide: Boolean,
    edge: Dp,
    iconSize: Dp,
    visible: Boolean,
    onClick: () -> Unit,
) {
    val sideAlpha = playerSideAlpha(visible)
    val sideScale = playerSideScale(visible)
    Box(
        modifier = Modifier
            .align(if (startSide) Alignment.CenterStart else Alignment.CenterEnd)
            .padding(start = if (startSide) edge else 0.dp, end = if (startSide) 0.dp else edge)
            .size(iconSize)
            .playerSideEffect(alpha = sideAlpha, scale = sideScale),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painter = painterResource(iconRes),
            contentDescription = contentDescription,
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (visible) {
                        Modifier.playerPressEffect(onTap = onClick)
                    } else {
                        Modifier
                    }
                ),
        )
    }
}

@Composable
fun PlayerSpeedBoostHint(state: PlayerUiState, onLockClicked: () -> Unit = {}) {
    val locked = state.speedBoostLocked
    PlayerHintVisibility(visible = state.speedBoostVisible && !state.tipVisible) {
        HintPillLayer {
            Row(
                modifier = if (locked) Modifier.clickable(onClick = onLockClicked) else Modifier,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "%.2f X".format(state.speedBoostValue),
                    color = Color.White,
                    fontSize = playerTextSize(R.dimen.ts_26),
                    fontWeight = FontWeight.Bold,
                )
                if (locked) {
                    Spacer(Modifier.width(playerDim(R.dimen.vs_12)))
                    Text(
                        text = stringResource(Res.string.player_speed_boost_locked),
                        color = Color.White.copy(alpha = 0.85f),
                        fontSize = playerTextSize(R.dimen.ts_20),
                    )
                }
            }
        }
    }
}

@Composable
fun PlayerSleepTimerBadge(state: PlayerUiState, onClick: () -> Unit) {
    val endOfEpisode = state.sleepTimerEndOfEpisode
    val remaining = state.sleepTimerRemainingMs
    if (!endOfEpisode && remaining <= 0L) return

    val text = if (endOfEpisode) {
        stringResource(Res.string.player_sleep_timer_end_of_episode_badge)
    } else {
        stringResource(Res.string.player_sleep_timer_remaining, formatSleepRemaining(remaining))
    }
    Box(Modifier.fillMaxSize()) {
        Row(
            Modifier
                .align(Alignment.TopEnd)
                .padding(end = playerEdgePadding(), top = playerDim(R.dimen.vs_60))
                .shadow(4.dp, PillShape)
                .background(Color.Black.copy(alpha = OVERLAY_PILL_ALPHA), PillShape)
                .clickable(onClick = onClick)
                .padding(horizontal = playerDim(R.dimen.vs_20), vertical = playerDim(R.dimen.vs_5)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = text,
                color = Color.White,
                fontSize = playerTextSize(R.dimen.ts_20),
            )
        }
    }
}

@Composable
fun PlayerIntroSkipPrompt(
    state: PlayerUiState,
    onSkipNow: () -> Unit,
    onCancel: () -> Unit,
) {
    val prompt = state.introSkipPrompt ?: return
    val label = if (prompt.kind == IntroSkipPromptKind.INTRO) {
        stringResource(Res.string.player_intro_skip_countdown, prompt.remainingSec)
    } else {
        stringResource(Res.string.player_credits_skip_countdown, prompt.remainingSec)
    }
    Box(Modifier.fillMaxSize()) {
        Row(
            Modifier
                .align(Alignment.BottomEnd)
                .padding(end = playerEdgePadding(), bottom = playerDim(R.dimen.vs_60))
                .shadow(4.dp, PillShape)
                .background(Color.Black.copy(alpha = OVERLAY_PILL_ALPHA), PillShape)
                .padding(horizontal = playerDim(R.dimen.vs_20), vertical = playerDim(R.dimen.vs_5)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                color = Color.White,
                fontSize = playerTextSize(R.dimen.ts_20),
            )
            Spacer(Modifier.width(playerDim(R.dimen.vs_10)))
            Text(
                text = stringResource(Res.string.player_intro_skip_now),
                color = Color.White,
                fontSize = playerTextSize(R.dimen.ts_20),
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clickable(onClick = onSkipNow),
            )
            Spacer(Modifier.width(playerDim(R.dimen.vs_10)))
            Text(
                text = stringResource(Res.string.player_intro_skip_cancel),
                color = Color.White.copy(alpha = 0.8f),
                fontSize = playerTextSize(R.dimen.ts_20),
                modifier = Modifier.clickable(onClick = onCancel),
            )
        }
    }
}

private fun formatSleepRemaining(ms: Long): String {
    val totalSeconds = ((ms + 999L) / 1000L).coerceAtLeast(0L)
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.ROOT, "%02d:%02d", minutes, seconds)
    }
}
