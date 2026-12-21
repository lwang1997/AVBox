@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.github.avbox.desktop.page

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.player.state.PlayerActions
import com.github.avbox.osc.player.state.PlayerUiState
import com.github.avbox.osc.ui.player.OVERLAY_PILL_ALPHA
import com.github.avbox.osc.ui.player.playerDim
import com.github.avbox.osc.ui.player.playerEdgePadding
import com.github.avbox.osc.ui.player.playerPressEffect
import com.github.avbox.osc.ui.player.playerTextSize
import com.github.avbox.ui.resources.Res
import com.github.avbox.ui.resources.player_ic_forward_10
import com.github.avbox.ui.resources.player_ic_fullscreen
import com.github.avbox.ui.resources.player_ic_menu_audio
import com.github.avbox.ui.resources.player_ic_menu_danmu
import com.github.avbox.ui.resources.player_ic_menu_episodes
import com.github.avbox.ui.resources.player_ic_menu_subtitle
import com.github.avbox.ui.resources.player_ic_menu_video
import com.github.avbox.ui.resources.player_ic_next
import com.github.avbox.ui.resources.player_ic_params
import com.github.avbox.ui.resources.player_ic_pause
import com.github.avbox.ui.resources.player_ic_pip
import com.github.avbox.ui.resources.player_ic_play
import com.github.avbox.ui.resources.player_ic_prev
import com.github.avbox.ui.resources.player_ic_replay_10
import com.github.avbox.ui.resources.player_ic_close
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource

/*
 * 手机版播放器控制层的桌面移植：尺寸/层级/渐变与 app 模块的 PlayerTopBar / PlayerBottomBar 对齐，
 * 但去掉安卓专属项（电池、投屏、弹幕、PiP、旋转），桌面只保留可落地的字幕 / 音轨 / 全屏。
 */

internal val DefaultTopGradient = Brush.verticalGradient(
    0f to Color.Black.copy(alpha = 0.65f),
    0.45f to Color.Black.copy(alpha = 0.28f),
    1f to Color.Transparent,
)

internal val DefaultBottomGradient = Brush.verticalGradient(
    0f to Color.Transparent,
    0.5f to Color.Black.copy(alpha = 0.35f),
    1f to Color.Black.copy(alpha = 0.7f),
)

@Composable
internal fun DesktopPlayerTopBar(
    state: PlayerUiState,
    actions: PlayerActions,
    fullscreen: Boolean,
    onDanmuSettings: () -> Unit,
    onToggleFullscreen: () -> Unit,
    onTogglePip: () -> Unit,
    pipAvailable: Boolean = true,
) {
    val edge = playerEdgePadding()
    val sizeLine = listOf(state.videoSize, state.videoQuality)
        .filter { it.isNotBlank() }
        .joinToString(" · ")
    Box(Modifier.fillMaxWidth()) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(playerDim(140f))
                .background(DefaultTopGradient),
        )
        Row(
            Modifier
                .fillMaxWidth()
                .padding(
                    start = edge,
                    end = edge,
                    top = playerDim(12f),
                    bottom = playerDim(5f),
                ),
            verticalAlignment = Alignment.Top,
        ) {
            Row(
                Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(playerDim(36f))
                        .playerPressEffect(onTap = actions::onBackClicked),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        painter = painterResource(Res.drawable.player_ic_close),
                        contentDescription = "关闭",
                        modifier = Modifier.size(30.dp),
                    )
                }
                Column(Modifier.padding(start = playerDim(10f))) {
                    Text(
                        text = state.title,
                        color = Color.White,
                        fontSize = playerTextSize(26f),
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (sizeLine.isNotBlank()) {
                        Text(
                            text = sizeLine,
                            color = Color.White.copy(alpha = 0.72f),
                            fontSize = playerTextSize(18f),
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                }
            }
            Column(horizontalAlignment = Alignment.End) {
                if (state.sysTime.isNotBlank()) {
                    Text(
                        text = state.sysTime,
                        color = Color.White,
                        fontSize = playerTextSize(18f),
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        modifier = Modifier.padding(bottom = playerDim(4f)),
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TopAction(
                        iconRes = Res.drawable.player_ic_menu_subtitle,
                        description = "字幕",
                        onClick = actions::onSubtitleClicked,
                    )
                    TopAction(
                        iconRes = Res.drawable.player_ic_menu_danmu,
                        description = "弹幕设置",
                        onClick = onDanmuSettings,
                    )
                    TopAction(
                        iconRes = Res.drawable.player_ic_menu_audio,
                        description = "音轨",
                        onClick = actions::onAudioTrackClicked,
                    )
                    TopAction(
                        iconRes = Res.drawable.player_ic_menu_video,
                        description = "视频轨",
                        onClick = actions::onVideoTrackClicked,
                    )
                    if (pipAvailable) {
                        TopAction(
                            iconRes = Res.drawable.player_ic_pip,
                            description = "画中画",
                            onClick = onTogglePip,
                        )
                    }
                    TopAction(
                        iconRes = Res.drawable.player_ic_fullscreen,
                        description = if (fullscreen) "退出全屏" else "全屏",
                        onClick = onToggleFullscreen,
                    )
                }
            }
        }
    }
}

/** 对齐手机端 PlayerTopBar 的图标墨迹缩放。 */
private val TopActionIconScale: Map<DrawableResource, Float> = mapOf(
    Res.drawable.player_ic_menu_subtitle to 0.97f,
    Res.drawable.player_ic_menu_danmu to 0.90f,
    Res.drawable.player_ic_menu_audio to 0.96f,
    Res.drawable.player_ic_menu_video to 0.96f,
    Res.drawable.player_ic_pip to 0.92f,
)

@Composable
private fun TopAction(
    iconRes: DrawableResource,
    description: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .size(playerDim(60f))
            .alpha(if (enabled) 1f else 0.4f)
            .playerPressEffect(onTap = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painter = painterResource(iconRes),
            contentDescription = description,
            // 与手机端一致：不同图标的墨迹占比不同，单独缩放避免视觉大小不一致
            modifier = Modifier.size(playerDim(38f) * (TopActionIconScale[iconRes] ?: 1f)),
        )
    }
}

@Composable
internal fun DesktopPlayerBottomBar(
    state: PlayerUiState,
    actions: PlayerActions,
    onEpisodes: () -> Unit,
    onParams: () -> Unit,
    liveMode: Boolean = false,
) {
    val edge = playerEdgePadding()
    Column(
        Modifier
            .fillMaxWidth()
            .background(DefaultBottomGradient)
            .padding(start = edge, end = edge, top = 10.dp, bottom = 6.dp),
    ) {
        // 直播没有明确时长，隐藏进度条与时间胶囊
        if (!liveMode) {
            Box(Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
                TimePill(state = state, modifier = Modifier.align(Alignment.CenterStart))
                if (state.netSpeedTopRight.isNotBlank()) {
                    InfoPill(modifier = Modifier.align(Alignment.CenterEnd)) {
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
            Row(verticalAlignment = Alignment.CenterVertically) {
                DesktopSeekRow(
                    state = state,
                    actions = actions,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(top = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TransportRow(
                state = state,
                actions = actions,
                liveMode = liveMode,
                modifier = Modifier.weight(1f),
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(playerDim(12f)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!liveMode) {
                    TransportButton(
                        iconRes = Res.drawable.player_ic_menu_episodes,
                        description = "选集",
                        box = playerDim(70f),
                        scale = 0.66f,
                        onClick = onEpisodes,
                    )
                }
                TransportButton(
                    iconRes = Res.drawable.player_ic_params,
                    description = "参数",
                    box = playerDim(70f),
                    scale = 0.55f,
                    onClick = onParams,
                )
            }
        }
    }
}

@Composable
private fun TimePill(state: PlayerUiState, modifier: Modifier = Modifier) {
    InfoPill(modifier) {
        Text(
            text = formatClock(state.seekPreviewOrPosition) + " / " + formatClock(state.duration),
            color = Color.White,
            fontSize = playerTextSize(20f),
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
    }
}

@Composable
private fun InfoPill(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Row(
        modifier
            .background(Color.Black.copy(alpha = OVERLAY_PILL_ALPHA), RoundedCornerShape(50))
            .padding(horizontal = playerDim(10f), vertical = playerDim(5f)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        content()
    }
}

@Composable
private fun TransportRow(
    state: PlayerUiState,
    actions: PlayerActions,
    liveMode: Boolean,
    modifier: Modifier = Modifier,
) {
    val gap = playerDim(12f)
    val preferred = playerDim(70f)
    BoxWithConstraints(modifier) {
        val playing = state.playbackActive
        // 直播只保留播放/暂停，去掉 10 秒跳转与上下集
        val box = if (liveMode) {
            preferred
        } else {
            minOf(preferred, (maxWidth - gap * 4) / 5).coerceAtLeast(1.dp)
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(gap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!liveMode) {
                TransportButton(
                    iconRes = Res.drawable.player_ic_replay_10,
                    description = "后退 10 秒",
                    box = box,
                    scale = 0.51f,
                    onClick = { actions.onSeekRelative(-10_000L) },
                )
            }
            TransportButton(
                iconRes = if (playing) Res.drawable.player_ic_pause else Res.drawable.player_ic_play,
                description = if (playing) "暂停" else "播放",
                box = box,
                scale = if (playing) 0.71f else 0.82f,
                onClick = actions::onPlayPauseClicked,
            )
            if (!liveMode) {
                TransportButton(
                    iconRes = Res.drawable.player_ic_forward_10,
                    description = "前进 10 秒",
                    box = box,
                    scale = 0.51f,
                    onClick = { actions.onSeekRelative(10_000L) },
                )
                TransportButton(
                    iconRes = Res.drawable.player_ic_prev,
                    description = "上一集",
                    box = box,
                    scale = 0.80f,
                    onClick = actions::onPreClicked,
                )
                TransportButton(
                    iconRes = Res.drawable.player_ic_next,
                    description = "下一集",
                    box = box,
                    scale = 0.80f,
                    onClick = actions::onNextClicked,
                )
            }
        }
    }
}

@Composable
internal fun TransportButton(
    iconRes: DrawableResource,
    description: String,
    box: Dp,
    scale: Float,
    onClick: () -> Unit,
) {
    Box(
        Modifier.size(box),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painter = painterResource(iconRes),
            contentDescription = description,
            modifier = Modifier
                .size(box * scale)
                .playerPressEffect(onTap = onClick),
        )
    }
}

private const val SEEK_MAX = 1000

private val SeekTrackHeight = 5.dp

private val SeekThumbRadius = 6.dp

private val SeekThumbRadiusActive = 9.dp

@Composable
private fun DesktopSeekRow(
    state: PlayerUiState,
    actions: PlayerActions,
    modifier: Modifier,
) {
    var draggingLocal by remember { mutableStateOf(false) }
    var dragProgress by remember { mutableStateOf(0f) }

    val seekModifier = modifier
        .height(playerDim(30f))
        .onPointerEvent(PointerEventType.Scroll) { event ->
            val delta = event.changes.firstOrNull()?.scrollDelta ?: return@onPointerEvent
            val dir = when {
                delta.y != 0f -> if (delta.y > 0) 1 else -1
                delta.x != 0f -> if (delta.x > 0) 1 else -1
                else -> 0
            }
            if (dir != 0 && state.duration > 0) {
                actions.onSeekStep(dir)
                event.changes.forEach { it.consume() }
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
                    if (draggingLocal) actions.onSeekFinished(dragProgress.toInt())
                    draggingLocal = false
                },
                onDragCancel = {
                    if (draggingLocal) actions.onSeekCancelled()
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

    val thumbRadiusDp = if (draggingLocal || state.dragging) SeekThumbRadiusActive else SeekThumbRadius
    Canvas(seekModifier) {
        val progress: Float = when {
            (state.dragging || draggingLocal) && state.duration > 0 ->
                state.seekPreviewPositionMs.toFloat() / state.duration * SEEK_MAX
            state.duration > 0 -> state.position.toFloat() / state.duration * SEEK_MAX
            else -> 0f
        }
        val buffered = if (state.duration > 0) state.bufferedPercent / 100f * SEEK_MAX else 0f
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
        val thumbRadius = thumbRadiusDp.toPx()
        drawCircle(
            Color.White,
            radius = thumbRadius,
            center = Offset(size.width * (progress / SEEK_MAX), centerY),
        )
    }
}

@Composable
internal fun DesktopPlayerInfoOsd(state: PlayerUiState) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Row(
            Modifier
                .padding(horizontal = playerDim(40f))
                .background(Color.Black.copy(alpha = 0.82f), RoundedCornerShape(playerDim(8f)))
                .padding(horizontal = playerDim(18f), vertical = playerDim(14f)),
        ) {
            OsdColumn(state.infoOsdLeft)
            Spacer(Modifier.width(playerDim(40f)))
            OsdColumn(state.infoOsdRight)
        }
    }
}

@Composable
private fun OsdColumn(rows: List<Pair<String, String>>) {
    Column(verticalArrangement = Arrangement.spacedBy(playerDim(6f))) {
        rows.forEach { (label, value) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = label,
                    color = Color.White.copy(alpha = 0.6f),
                    fontSize = playerTextSize(18f),
                    modifier = Modifier.widthIn(min = playerDim(60f)),
                )
                Spacer(Modifier.width(playerDim(12f)))
                Text(
                    text = value,
                    color = Color.White,
                    fontSize = playerTextSize(18f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

private fun formatClock(ms: Int): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}
