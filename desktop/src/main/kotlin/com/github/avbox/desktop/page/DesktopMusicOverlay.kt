package com.github.avbox.desktop.page

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.avbox.desktop.data.DesktopMusicLrc
import com.github.avbox.desktop.data.DesktopMusicPlayMode
import com.github.avbox.desktop.data.DesktopMusicSettings

private val MUSIC_BG_TOP = Color(0xFF15161C)
private val MUSIC_BG_BOTTOM = Color(0xFF090A0D)
private val MUSIC_TEXT = Color(0xFFF2F3F5)
private val MUSIC_DIM = Color(0xFF9AA0AC)

/** 音乐模式全屏层：左侧歌曲与播放控制，右侧同步歌词。 */
@Composable
internal fun DesktopMusicOverlay(
    title: String,
    subtitle: String,
    lyricLines: List<DesktopMusicLrc.Line>,
    lyricLoading: Boolean,
    positionMs: Long,
    durationMs: Long,
    playing: Boolean,
    playMode: DesktopMusicPlayMode,
    onTogglePlay: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Long) -> Unit,
    onCycleMode: () -> Unit,
    onExitMusic: () -> Unit,
) {
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(MUSIC_BG_TOP, MUSIC_BG_BOTTOM))),
    ) {
        val wide = maxWidth >= 760.dp
        val currentLine = lyricLines.indexOfLast { positionMs >= it.timeMs }
        if (wide) {
            Row(Modifier.fillMaxSize().padding(horizontal = 48.dp, vertical = 32.dp)) {
                MusicInfoPane(
                    modifier = Modifier.weight(0.45f),
                    title = title,
                    subtitle = subtitle,
                    positionMs = positionMs,
                    durationMs = durationMs,
                    playing = playing,
                    playMode = playMode,
                    onTogglePlay = onTogglePlay,
                    onPrev = onPrev,
                    onNext = onNext,
                    onSeek = onSeek,
                    onCycleMode = onCycleMode,
                    onExitMusic = onExitMusic,
                )
                Spacer(Modifier.width(32.dp))
                LyricsPane(
                    modifier = Modifier.weight(0.55f),
                    lines = lyricLines,
                    loading = lyricLoading,
                    currentIndex = currentLine,
                )
            }
        } else {
            Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 20.dp)) {
                MusicInfoPane(
                    modifier = Modifier.fillMaxWidth(),
                    title = title,
                    subtitle = subtitle,
                    positionMs = positionMs,
                    durationMs = durationMs,
                    playing = playing,
                    playMode = playMode,
                    onTogglePlay = onTogglePlay,
                    onPrev = onPrev,
                    onNext = onNext,
                    onSeek = onSeek,
                    onCycleMode = onCycleMode,
                    onExitMusic = onExitMusic,
                )
                Spacer(Modifier.height(16.dp))
                LyricsPane(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    lines = lyricLines,
                    loading = lyricLoading,
                    currentIndex = currentLine,
                )
            }
        }
    }
}

@Composable
private fun MusicInfoPane(
    modifier: Modifier,
    title: String,
    subtitle: String,
    positionMs: Long,
    durationMs: Long,
    playing: Boolean,
    playMode: DesktopMusicPlayMode,
    onTogglePlay: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Long) -> Unit,
    onCycleMode: () -> Unit,
    onExitMusic: () -> Unit,
) {
    var dragValue by remember { mutableStateOf<Float?>(null) }
    Column(modifier = modifier, verticalArrangement = Arrangement.Center) {
        TextButton(
            onClick = onExitMusic,
            modifier = Modifier.align(Alignment.Start),
        ) {
            Text("返回视频", color = MUSIC_DIM)
        }
        Spacer(Modifier.height(12.dp))
        Text(
            text = title.ifBlank { "未知曲目" },
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.SemiBold,
            color = MUSIC_TEXT,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MUSIC_DIM,
            modifier = Modifier.padding(top = 6.dp),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(24.dp))
        Slider(
            value = dragValue ?: positionMs.toFloat(),
            onValueChange = { dragValue = it },
            onValueChangeFinished = {
                dragValue?.let { onSeek(it.toLong()) }
                dragValue = null
            },
            valueRange = 0f..durationMs.coerceAtLeast(1L).toFloat(),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = DesktopMusicSettings.formatTime(dragValue?.toLong() ?: positionMs),
                style = MaterialTheme.typography.labelSmall,
                color = MUSIC_DIM,
            )
            Text(
                text = DesktopMusicSettings.formatTime(durationMs),
                style = MaterialTheme.typography.labelSmall,
                color = MUSIC_DIM,
            )
        }
        Spacer(Modifier.height(16.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            TextButton(onClick = onPrev) { Text("上一首", color = MUSIC_TEXT) }
            Button(onClick = onTogglePlay, shape = RoundedCornerShape(24.dp)) {
                Text(if (playing) "暂停" else "播放")
            }
            TextButton(onClick = onNext) { Text("下一首", color = MUSIC_TEXT) }
            TextButton(onClick = onCycleMode) {
                Text(playMode.label, color = MUSIC_DIM)
            }
        }
    }
}

@Composable
private fun LyricsPane(
    modifier: Modifier,
    lines: List<DesktopMusicLrc.Line>,
    loading: Boolean,
    currentIndex: Int,
) {
    if (lines.isEmpty()) {
        Box(modifier = modifier, contentAlignment = Alignment.Center) {
            Text(
                text = if (loading) "正在加载歌词…" else "暂无歌词",
                style = MaterialTheme.typography.bodyMedium,
                color = MUSIC_DIM,
            )
        }
        return
    }
    val state = rememberLazyListState()
    LaunchedEffect(currentIndex) {
        if (currentIndex >= 0) {
            state.animateScrollToItem((currentIndex - 2).coerceAtLeast(0))
        }
    }
    LazyColumn(
        modifier = modifier,
        state = state,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item { Spacer(Modifier.height(48.dp)) }
        itemsIndexed(lines) { index, line ->
            val active = index == currentIndex
            Text(
                text = line.text,
                style = if (active) {
                    MaterialTheme.typography.titleLarge
                } else {
                    MaterialTheme.typography.bodyLarge
                },
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                color = if (active) MUSIC_TEXT else MUSIC_DIM.copy(alpha = 0.7f),
                textAlign = TextAlign.Start,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        item { Spacer(Modifier.height(64.dp)) }
    }
}
