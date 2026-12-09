package com.github.avbox.osc.ui.player

import android.content.res.Configuration
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.R
import com.github.avbox.osc.api.ApiConfig
import com.github.avbox.osc.player.state.PlayerActions
import com.github.avbox.osc.player.state.PlayerUiState
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.PlayerUtils.stringForTime
import com.github.avbox.ui.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import org.jetbrains.compose.resources.DrawableResource

private const val SEEK_MAX = 1000

private const val SEEK_STEP_MS = 10_000L

// 小窗按钮保持固定触摸尺寸，不随容器缩小
private val PreviewButtonBox = 40.dp

/**
 * 小窗控制行走单行布局的最小宽度：播放 40 + 时间约 120 + 3×(40+6) = 316dp，再留点余量。
 * 窄于它就折成两行——小窗宽度是按**视频画面比例**收进 Hero 约束框的，竖屏片只有一百多 dp，
 * 单行固定尺寸会把右侧的画中画 / 选集 / 全屏挤出窗口。
 */
private val PreviewSingleRowMinWidth = 320.dp

/*
 * 图标绘制尺寸 = 容器 × 比例。这几个比例不是「等比缩放」，而是按墨迹高度逐个标定的：
 * 同一画布下各家图标的墨迹占比差别极大（已用 pathData 算过包围盒与面积）：
 *
 *   ↺10  墨迹占画布 75%×86%，面积 22%（细线圆环，框大而轻）
 *   ⏸    墨迹占画布 50%×58%，面积 18%（两片实心条）
 *   ⏮⏭   墨迹占画布 54%×50%，面积 13%（实心三角，框小而重）
 *
 * 所以纯等比缩放会让环显小、三角显重；纯按面积归一又会把环放大成 87px 高（实测更乱）。
 * 现在的取值是让「墨迹高度落到 70–76px」这个窄区间，同时接受面积仍有约 1.6 倍梯度
 * （实心滑块天然比细线环重）。真机 3200px 截图复测：高度 76/72/70，居中误差 ≤1.5px。
 *
 * 下面的数值已经整体乘过 ICON_SCALE：早先直接按满容器给，真机上整排偏大，
 * 四周还挤掉了触摸区。以后要整体放大/缩小，只改 ICON_SCALE 再重算，别单独动某一项。
 */
private const val ICON_SCALE = 0.86f

private const val RATIO_TRANSPORT_SEEK = 0.588f * ICON_SCALE   // ↺10 / ↻10 → 66×76
private const val RATIO_TRANSPORT_SKIP = 0.930f * ICON_SCALE   // ⏮ / ⏭   → 75×70
private const val RATIO_TRANSPORT_PLAY = 0.953f * ICON_SCALE   // ▶        → 高 74
private const val RATIO_TRANSPORT_PAUSE = 0.826f * ICON_SCALE  // ⏸（双竖条比三角更重，收一点）→ 59×72
private const val RATIO_ACTION_EPISODES = 0.767f * ICON_SCALE  // 选集（三横线+三角，宽扁）→ 高 70
private const val RATIO_ACTION_MORE = 0.640f * ICON_SCALE      // 参数（滑杆，墨迹近满方块）→ 72×72

private const val RATIO_PREVIEW_PLAY = 0.78f * ICON_SCALE
private const val RATIO_PREVIEW_PAUSE = 0.69f * ICON_SCALE
private const val RATIO_PREVIEW_ACTION = 0.55f * ICON_SCALE   // 画中画 / 选集 / 全屏

/** 选集图标的墨迹中心比画布中心低 5.3%，单独做光学校正，避免整排里看着往下掉。 */
private fun opticalOffsetY(icon: DrawableResource, size: Dp): Dp =
    (if (icon == Res.drawable.player_ic_menu_episodes) -0.053f * size.value else 0f).dp

private val SeekTrackHeight = 5.dp

private val SeekThumbRadius = 6.dp

private val SeekThumbRadiusActive = 9.dp

// 诊断用：上一次实际绘制的进度比例，仅用于避免重复打印
private var lastDrawnProgress = Float.NaN

@Composable
fun PlayerBottomBar(
    state: PlayerUiState,
    actions: PlayerActions,
    modifier: Modifier = Modifier,
) {
    val edge = playerEdgePadding()
    val configuration = LocalConfiguration.current
    val portraitActions = configuration.orientation == Configuration.ORIENTATION_PORTRAIT
    val bottomPad = if (state.previewMode) {
        (16.dp + playerDim(42f) / 2 - PreviewButtonBox / 2).coerceAtLeast(0.dp)
    } else {
        6.dp
    }
    Column(
        modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    0f to Color.Transparent,
                    0.5f to Color.Black.copy(alpha = 0.35f),
                    1f to Color.Black.copy(alpha = 0.7f),
                )
            )
            .padding(start = edge, end = edge, top = 10.dp, bottom = bottomPad)
    ) {
        if (!state.previewMode) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(bottom = 4.dp)
            ) {
                PlayerTimePill(state = state, modifier = Modifier.align(Alignment.CenterStart))
                if (state.netSpeedTopRightVisible && state.netSpeedTopRight.isNotBlank()) {
                    PlayerInfoPill(modifier = Modifier.align(Alignment.CenterEnd)) {
                        Text(
                            text = state.netSpeedTopRight,
                            color = Color.White,
                            fontSize = playerTextSize(20f),
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        if (portraitActions && !state.previewMode) {
            PlayerActionIcons(
                actions = actions,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
                size = if (state.previewMode) TopBarActionSize else playerDim(70f),
                iconSize = if (state.previewMode) TopBarActionIconSize else playerDim(50f),
                spread = true,
            )
        }

        if (state.previewMode) {
            // 小窗紧凑底栏：两行布局，进度条独占一行；下面是固定尺寸的触摸友好大按钮，
            // 不随容器缩小，避免小窗里图标小到点不准。
            PlayerSeekRow(
                state = state,
                actions = actions,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 2.dp),
            )
            PreviewControlsRow(state = state, actions = actions)
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PlayerSeekRow(
                    state = state,
                    actions = actions,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        if (!state.previewMode) {
            PlayerActionRow(
                state = state,
                actions = actions,
                modifier = Modifier.padding(top = 6.dp),
            )
        }

        if (state.showParseRow && !state.previewMode) {
            val parseList = remember(state.parseListVersion) { ApiConfig.get().parseBeanList.toList() }
            Row(
                Modifier.padding(top = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(Res.string.player_menu_parse),
                    color = Color.White,
                    fontSize = playerTextSize(20f),
                    maxLines = 1,
                    modifier = Modifier.padding(end = playerDim(10f)),
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(playerDim(5f))) {
                    items(parseList.size) { index ->
                        val item = parseList[index]
                        PlayerMenuButton(
                            item.name.orEmpty(),
                            onClick = { actions.onParseSelected(index) },
                            textColor = if (item.isDefault) Color(0xFF02F8E1) else Color.White,
                            textSizeMm = 20f,
                        )
                    }
                }
            }
        }
    }
}


@Composable
private fun PlayerActionRow(
    state: PlayerUiState,
    actions: PlayerActions,
    modifier: Modifier = Modifier,
) {
    val actionBox = playerDim(70f)
    Row(
        modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlayerTransportRow(state = state, actions = actions, modifier = Modifier.weight(1f))
        Row(
            horizontalArrangement = Arrangement.spacedBy(playerDim(12f)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TransportButton(
                iconRes = Res.drawable.player_ic_menu_episodes,
                contentDescription = stringResource(Res.string.detail_episodes),
                box = actionBox,
                scale = RATIO_ACTION_EPISODES,
                onClick = actions::onEpisodeClicked,
            )
            TransportButton(
                iconRes = Res.drawable.player_ic_params,
                contentDescription = stringResource(Res.string.player_menu_more),
                box = actionBox,
                scale = RATIO_ACTION_MORE,
                onClick = actions::onParamsClicked,
            )
        }
    }
}

private const val TRANSPORT_COUNT = 5

internal const val TRANSPORT_PLAY_PAUSE_TAG = "playerTransportPlayPause"

@Composable
private fun PlayerTransportRow(
    state: PlayerUiState,
    actions: PlayerActions,
    modifier: Modifier = Modifier,
) {
    val gap = playerDim(12f)
    val preferred = playerDim(70f)
    BoxWithConstraints(modifier) {
        val box = minOf(preferred, (maxWidth - gap * (TRANSPORT_COUNT - 1)) / TRANSPORT_COUNT)
            .coerceAtLeast(1.dp)
        val playing = state.playbackActive
        Row(
            horizontalArrangement = Arrangement.spacedBy(gap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TransportButton(
                iconRes = Res.drawable.player_ic_replay_10,
                contentDescription = stringResource(Res.string.player_seek_back),
                box = box,
                scale = RATIO_TRANSPORT_SEEK,
                onClick = { actions.onSeekRelative(-SEEK_STEP_MS) },
            )
            TransportButton(
                iconRes = if (playing) Res.drawable.player_ic_pause else Res.drawable.player_ic_play,
                contentDescription = stringResource(if (playing) Res.string.common_pause else Res.string.common_play),
                box = box,
                scale = if (playing) RATIO_TRANSPORT_PAUSE else RATIO_TRANSPORT_PLAY,
                testTag = TRANSPORT_PLAY_PAUSE_TAG,
                onClick = actions::onPlayPauseClicked,
            )
            TransportButton(
                iconRes = Res.drawable.player_ic_forward_10,
                contentDescription = stringResource(Res.string.player_seek_forward),
                box = box,
                scale = RATIO_TRANSPORT_SEEK,
                onClick = { actions.onSeekRelative(SEEK_STEP_MS) },
            )
            TransportButton(
                iconRes = Res.drawable.player_ic_prev,
                contentDescription = stringResource(Res.string.player_prev_episode),
                box = box,
                scale = RATIO_TRANSPORT_SKIP,
                onClick = actions::onPreClicked,
            )
            TransportButton(
                iconRes = Res.drawable.player_ic_next,
                contentDescription = stringResource(Res.string.player_next_episode),
                box = box,
                scale = RATIO_TRANSPORT_SKIP,
                onClick = actions::onNextClicked,
            )
        }
    }
}

@Composable
private fun TransportButton(
    iconRes: DrawableResource,
    contentDescription: String,
    box: Dp,
    scale: Float,
    onClick: () -> Unit,
    testTag: String? = null,
) {
    val iconSize = box * scale
    Box(
        Modifier.size(box),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painter = painterResource(iconRes),
            contentDescription = contentDescription,
            modifier = Modifier
                .size(iconSize)
                .offset(y = opticalOffsetY(iconRes, iconSize))
                .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
                .playerPressEffect(onTap = onClick),
        )
    }
}

@Composable
private fun PlayerInfoPill(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    Row(
        modifier
            .background(Color.Black.copy(alpha = OVERLAY_PILL_ALPHA), RoundedCornerShape(50))
            .padding(
                horizontal = playerDim(10f),
                vertical = playerDim(5f),
            ),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

@Composable
private fun PlayerTimePill(state: PlayerUiState, modifier: Modifier = Modifier) {
    PlayerInfoPill(modifier) { TimeRangeText(state) }
}

@Composable
private fun TimeRangeText(state: PlayerUiState) {
    Text(
        text = stringForTime(state.seekPreviewOrPosition) + " / " + stringForTime(state.duration),
        color = Color.White,
        fontSize = playerTextSize(20f),
        fontWeight = FontWeight.Medium,
        maxLines = 1,
    )
}

@Composable
private fun CurrentTimeText(state: PlayerUiState, modifier: Modifier = Modifier) {
    // 小窗紧凑底栏里只有这一处时间（左上角「已播 / 总长」药丸在 previewMode 下是隐藏的），
    // 所以把总时长一起带上，与全屏时的药丸同一格式；总长未知（直播 / 还没读到）时只显示已播。
    val text = if (state.duration > 0) {
        stringForTime(state.seekPreviewOrPosition) + " / " + stringForTime(state.duration)
    } else {
        stringForTime(state.seekPreviewOrPosition)
    }
    Text(
        text = text,
        color = Color.White,
        fontSize = playerTextSize(20f),
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        textAlign = TextAlign.End,
        modifier = modifier.widthIn(min = 48.dp),
    )
}

@Composable
private fun PreviewActionButton(
    iconRes: DrawableResource,
    contentDescription: String,
    onClick: () -> Unit,
) {
    val iconSize = PreviewButtonBox * RATIO_PREVIEW_ACTION
    Box(
        modifier = Modifier
            .padding(start = 6.dp)
            .size(PreviewButtonBox)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painter = painterResource(iconRes),
            contentDescription = contentDescription,
            colorFilter = ColorFilter.tint(Color.White.copy(alpha = 0.9f)),
            modifier = Modifier
                .size(iconSize)
                .offset(y = opticalOffsetY(iconRes, iconSize)),
        )
    }
}

/**
 * 小窗控制行：窗口够宽时保持原来的单行（时间在左、三个动作按钮在右）；
 * 窄于 [PreviewSingleRowMinWidth] 时折成两行，第一行播放 + 时间、第二行三个动作按钮靠右。
 * 两种布局里按钮尺寸都不缩放（保持 40dp 触摸区），宁可折行也不把图标缩到点不准。
 */
@Composable
private fun PreviewControlsRow(
    state: PlayerUiState,
    actions: PlayerActions,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth >= PreviewSingleRowMinWidth) {
            // 左组可收缩（weight + fill=false）：即便时间串很长，也只会先压缩时间，
            // 右边三个按钮始终拿得到 3×46dp，不会被挤出窗口
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f, fill = false),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PreviewPlayPauseButton(state, actions)
                    CurrentTimeText(state)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PreviewActionButtons(actions)
                }
            }
        } else {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PreviewPlayPauseButton(state, actions)
                    CurrentTimeText(state)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PreviewActionButtons(actions)
                }
            }
        }
    }
}

/** 小窗右侧三个动作按钮：画中画 / 选集 / 全屏。 */
@Composable
private fun RowScope.PreviewActionButtons(actions: PlayerActions) {
    PreviewActionButton(
        iconRes = Res.drawable.player_ic_pip,
        contentDescription = stringResource(Res.string.player_picture_in_picture),
        onClick = actions::onPictureInPictureClicked,
    )
    PreviewActionButton(
        iconRes = Res.drawable.player_ic_menu_episodes,
        contentDescription = stringResource(Res.string.detail_episodes),
        onClick = actions::onEpisodeClicked,
    )
    PreviewActionButton(
        iconRes = Res.drawable.player_ic_fullscreen,
        contentDescription = stringResource(Res.string.player_fullscreen),
        onClick = actions::onFullscreenClicked,
    )
}

@Composable
private fun PreviewPlayPauseButton(state: PlayerUiState, actions: PlayerActions) {
    val playing = state.playbackActive
    val iconRes = if (playing) Res.drawable.player_ic_pause else Res.drawable.player_ic_play
    val iconSize = PreviewButtonBox * if (playing) RATIO_PREVIEW_PAUSE else RATIO_PREVIEW_PLAY
    Box(
        modifier = Modifier.size(PreviewButtonBox),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painter = painterResource(iconRes),
            contentDescription = stringResource(if (playing) Res.string.common_pause else Res.string.common_play),
            colorFilter = ColorFilter.tint(Color.White.copy(alpha = 0.9f)),
            modifier = Modifier
                .size(iconSize)
                .offset(y = opticalOffsetY(iconRes, iconSize))
                .playerPressEffect(onTap = actions::onPlayPauseClicked),
        )
    }
}

@Composable
private fun PlayerSeekRow(
    state: PlayerUiState,
    actions: PlayerActions,
    modifier: Modifier,
) {
    var draggingLocal by remember { mutableStateOf(false) }
    var dragProgress by remember { mutableStateOf(0f) }

    val thumbActive = draggingLocal || state.dragging
    val density = LocalDensity.current
    val thumbRadiusDp = animateFloatAsState(
        targetValue = if (thumbActive) SeekThumbRadiusActive.value else SeekThumbRadius.value,
        animationSpec = tween(
            durationMillis = if (thumbActive) PLAYER_IN_MS else PLAYER_OUT_MS,
            easing = if (thumbActive) PLAYER_ENTER_EASING else PLAYER_EXIT_EASING,
        ),
        label = "seekThumbRadius",
    ).value
    val thumbRadiusPx = with(density) { thumbRadiusDp.dp.toPx() }

    // 触摸高度按 42dp 给（轨道本身仍只有几 dp 高）：30dp 时拖动/点击的命中区偏小，
    // 拇指落点常落在轨道外 ±2dp 就失败。
    var seekModifier = modifier
        .height(playerDim(42f))
        .pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent()
                    if (event.type == PointerEventType.Scroll && state.duration > 0) {
                        val delta = event.changes.firstOrNull()?.scrollDelta ?: continue
                        val dir = when {
                            delta.y != 0f -> if (delta.y > 0) 1 else -1
                            delta.x != 0f -> if (delta.x > 0) 1 else -1
                            else -> continue
                        }
                        actions.onSeekStep(dir)
                        event.changes.forEach { it.consume() }
                    }
                }
            }
        }
        .pointerInput(Unit) {
            detectTapGestures { offset ->
                if (state.duration <= 0) return@detectTapGestures
                val target = (offset.x / size.width * SEEK_MAX).toInt().coerceIn(0, SEEK_MAX)
                actions.onSeekStarted()
                actions.onSeekPreview(target)
                actions.onSeekFinished(target)
            }
        }
        .pointerInput(Unit) {
            detectHorizontalDragGestures(
                onDragStart = { offset ->
                    if (state.duration > 0) {
                        actions.onSeekStarted()
                        draggingLocal = true
                        dragProgress = (offset.x / size.width * SEEK_MAX).coerceIn(0f, SEEK_MAX.toFloat())
                        actions.onSeekPreview(dragProgress.toInt())
                    }
                },
                onDragEnd = {
                    if (draggingLocal) {
                        actions.onSeekFinished(dragProgress.toInt())
                    }
                    draggingLocal = false
                },
                onDragCancel = {
                    if (draggingLocal) {
                        actions.onSeekCancelled()
                    }
                    draggingLocal = false
                },
            ) { change, dragAmount ->
                if (draggingLocal) {
                    dragProgress = (dragProgress + dragAmount / size.width * SEEK_MAX)
                        .coerceIn(0f, SEEK_MAX.toFloat())
                    actions.onSeekPreview(dragProgress.toInt())
                    change.consume()
                }
            }
        }

    Canvas(seekModifier) {
        val progress: Float = when {
            state.dragging && state.duration > 0 ->
                state.seekPreviewPositionMs.toFloat() / state.duration * SEEK_MAX
            state.duration > 0 -> state.position.toFloat() / state.duration * SEEK_MAX
            else -> 0f
        }
        if (!state.dragging && lastDrawnProgress != progress) {
            lastDrawnProgress = progress
            AppLog.i(
                "echo-bar-draw: progress=$progress uiPosition=${state.position}"
                    + " uiDuration=${state.duration} dragging=${state.dragging}",
            )
        }
        val buffered: Float =
            if (state.duration > 0) state.bufferedPercent / 100f * SEEK_MAX else 0f
        val trackHeight = SeekTrackHeight.toPx()
        val centerY = size.height / 2
        val corner = CornerRadius(trackHeight / 2)
        drawRoundRect(
            color = Color(0x4DFFFFFF),
            topLeft = Offset(0f, centerY - trackHeight / 2),
            size = androidx.compose.ui.geometry.Size(size.width, trackHeight),
            cornerRadius = corner,
        )
        if (buffered > 0f) {
            drawRoundRect(
                color = Color(0x66FFFFFF),
                topLeft = Offset(0f, centerY - trackHeight / 2),
                size = androidx.compose.ui.geometry.Size(size.width * (buffered / SEEK_MAX), trackHeight),
                cornerRadius = corner,
            )
        }
        if (progress > 0f) {
            drawRoundRect(
                color = Color.White.copy(alpha = 0.95f),
                topLeft = Offset(0f, centerY - trackHeight / 2),
                size = androidx.compose.ui.geometry.Size(size.width * (progress / SEEK_MAX), trackHeight),
                cornerRadius = corner,
            )
        }
        val thumbRadius = thumbRadiusPx
        val thumbCenter = Offset(size.width * (progress / SEEK_MAX), centerY)
        drawCircle(Color.White, radius = thumbRadius, center = thumbCenter)
        drawCircle(
            Color.White.copy(alpha = 0.55f),
            radius = thumbRadius,
            center = thumbCenter,
            style = Stroke(width = 2.dp.toPx()),
        )
    }
}
