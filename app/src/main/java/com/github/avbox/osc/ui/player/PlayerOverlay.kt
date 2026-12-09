package com.github.avbox.osc.ui.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalWindowInfo
import com.github.avbox.osc.download.DownloadConflict
import com.github.avbox.osc.ui.download.DownloadConflictDialog
import com.github.avbox.osc.ui.platform.screenOrientationLandscape
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.player.state.ParamsChoice
import com.github.avbox.osc.player.state.PlaybackSettingsState
import com.github.avbox.osc.player.state.PlayerActions
import com.github.avbox.osc.player.state.PlayerUiState
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.player.gesture.VideoGestureHandler
import com.github.avbox.osc.player.gesture.VideoGestureSession
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import com.github.avbox.ui.resources.*
import org.jetbrains.compose.resources.stringResource

@Composable
fun PlayerOverlay(
    state: PlayerUiState,
    actions: PlayerActions,
    decodeChoice: ParamsChoice,
    gestureHandler: VideoGestureHandler,
    gestureSession: (width: Int, height: Int, screenWidth: Int, downY: Float) -> VideoGestureSession,
    onTapPending: () -> Unit,
) {
    val screenWidthPx = LocalWindowInfo.current.containerSize.width
    val pictureInPicture = state.pictureInPicture
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .then(
                if (pictureInPicture) {
                    Modifier
                } else {
                    Modifier.videoGestureLayer(
                        handler = gestureHandler,
                        sessionProvider = { size, downY ->
                            val sizeW = size.width
                            val sizeH = size.height
                            if (state.overlayPanelOpen || sizeW <= 0 || sizeH <= 0) {
                                null
                            } else {
                                gestureSession(sizeW, sizeH, screenWidthPx, downY)
                            }
                        },
                        onTapPending = onTapPending,
                    )
                },
            ),
    ) {
        // 系统画中画里只保留画面，播放器按键/提示由系统 PiP 控制项接管
        if (pictureInPicture) return@BoxWithConstraints
        val iconBox = playerIconBox(maxWidth - playerEdgePadding() * 2)
        PlayerTipLayer(state)
        PlayerSlideVisibility(
            visible = state.topLeftVisible || (state.topRightVisible && !state.previewMode),
            fromTop = true,
        ) {
            PlayerTopBar(state, actions)
        }
        PlayerSlideVisibility(
            visible = state.controlsVisible,
            fromTop = false,
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            PlayerBottomBar(state, actions)
        }
        PlayerSlideHint(state)
        PlayerSeekHint(state)
        PlayerFadeVisibility(
            visible = state.loadingVisible && !state.tipVisible,
            enterMs = PLAYER_OSD_IN_MS,
            exitMs = if (state.tipVisible) 0 else PLAYER_OSD_OUT_MS,
        ) {
            PlayerLoadingLayer(state)
        }
        PlayerNetSpeedCenter(state)
        PlayerSideButtons(state, actions, iconBox)
        PlayerFadeVisibility(
            visible = state.infoOsdVisible,
            enterMs = PLAYER_OSD_IN_MS,
            exitMs = PLAYER_OSD_OUT_MS,
        ) {
            PlayerInfoOsd(state, actions, maxWidth)
        }
        PlayerSpeedBoostHint(state, actions::onSpeedBoostLockClicked)
        PlayerSleepTimerBadge(state, actions::onSleepTimerClicked)
        PlayerIntroSkipPrompt(state, actions::onIntroSkipNow, actions::onIntroSkipCancel)

        if (PlaybackSettingsState.config.miniProgress &&
            !state.controlsVisible &&
            !state.overlayPanelOpen &&
            !state.previewMode &&
            !state.loadingVisible &&
            state.duration > 0
        ) {
            PlayerMiniProgress(
                state = state,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }

        if (state.comparing) {
            CompareBadge(
                text = stringResource(Res.string.player_picture_compare_left),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = playerEdgePadding(), top = playerDim(12f)),
            )
            CompareBadge(
                text = stringResource(Res.string.player_picture_compare_right),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(end = playerEdgePadding(), top = playerDim(12f)),
            )
        }

        state.selectDialog?.let { dialogState ->
            PlayerSelectDialog(
                dialogState = dialogState,
                onDismiss = state::dismissSelectDialog,
            )
        }

        state.paramsSheet?.let { sheet ->
            PlayerParamsSheet(
                sheet = sheet,
                decodeChoice = decodeChoice,
                tab = state.paramsTab,
                onTabSelected = state::selectParamsTab,
                osdVisible = state.infoOsdVisible,
                onToggleOsd = actions::onInfoOsdClicked,
                slideFromEnd = screenOrientationLandscape(),
                onDismiss = state::dismissParamsSheet,
            )
        }

        state.downloadSheet?.let { sheet ->
            DownloadSheet(sheet) { state.dismissDownloadSheet() }
        }

        state.danmuSettingSheet?.let { sheet ->
            DanmuSettingSheet(sheet) { state.dismissDanmuSettingSheet() }
        }
        state.danmuSearchSheet?.let { sheet ->
            DanmuSearchSheet(sheet) { state.dismissDanmuSearchSheet() }
        }
        state.subtitleSheet?.let { sheet ->
            SubtitleSheet(sheet) { state.dismissSubtitleSheet() }
        }
        state.subtitleSearchSheet?.let { sheet ->
            SubtitleSearchSheet(sheet) { state.dismissSubtitleSearchSheet() }
        }

        val downloadConflict by DownloadConflict.current.collectAsState()
        downloadConflict?.let { prompt ->
            DownloadConflictDialog(prompt)
        }
    }

    LaunchedEffect(state.seekHintVisible, state.seekHintText) {
        if (state.seekHintVisible) {
            delay(1000)
            actions.hideSeekHint()
        }
    }
    LaunchedEffect(state.slideHintVisible, state.slideHintText) {
        if (state.slideHintVisible) {
            delay(1000)
            actions.hideSlideHint()
        }
    }
    LaunchedEffect(Unit) {
        while (true) {
            runCatching { actions.refreshSystemInfo() }
                .onFailure { AppLog.e("echo-osd-refresh-failed: $it") }
            delay(1000)
        }
    }
}

@Composable
private fun PlayerMiniProgress(state: PlayerUiState, modifier: Modifier = Modifier) {
    val fraction = if (state.duration > 0) {
        (state.position.toFloat() / state.duration.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    Canvas(
        modifier
            .fillMaxWidth()
            .height(3.dp)
            .background(Color.Black.copy(alpha = 0.25f)),
    ) {
        if (fraction <= 0f) return@Canvas
        drawRect(
            color = Color.White.copy(alpha = 0.86f),
            size = Size(size.width * fraction, size.height),
        )
    }
}

private const val PLAYER_DESIGN_WIDTH = 1280f

@Composable
private fun CompareBadge(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        color = Color.White,
        fontSize = playerTextSize(18f),
        fontWeight = FontWeight.Medium,
        modifier = modifier
            .background(
                Color.Black.copy(alpha = 0.55f),
                RoundedCornerShape(playerDim(5f)),
            )
            .padding(horizontal = playerDim(10f), vertical = playerDim(5f)),
    )
}

@Composable
internal fun PlayerMenuButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    textColor: Color = Color.White,
    textSizeMm: Float = 20f,
) {
    var pressed by remember { mutableStateOf(false) }
    val buttonModifier = modifier
        .pointerInput(onClick, onLongClick) {
            detectTapGestures(
                onPress = {
                    pressed = true
                    tryAwaitRelease()
                    pressed = false
                },
                onTap = { onClick() },
                onLongPress = onLongClick?.let { cb -> { cb() } },
            )
        }
        .background(
            if (pressed) Color.White.copy(alpha = 0.16f) else Color.Transparent,
            RoundedCornerShape(playerDim(5f)),
        )
        .padding(horizontal = playerDim(10f), vertical = playerDim(5f))
    Text(
        text = text,
        color = textColor,
        fontSize = playerTextSize(textSizeMm),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        fontWeight = if (pressed) FontWeight.Bold else FontWeight.Medium,
        modifier = buttonModifier,
    )
}


private const val PILL_MAX_ICONS = 8

@Composable
internal fun playerIconBox(availableWidth: Dp): Dp {
    val gap = playerDim(8f)
    return minOf(
        playerDim(70f),
        (availableWidth - gap * (PILL_MAX_ICONS + 1)) / PILL_MAX_ICONS,
    ).coerceAtLeast(1.dp)
}
