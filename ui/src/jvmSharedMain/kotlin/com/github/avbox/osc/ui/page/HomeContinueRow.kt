package com.github.avbox.osc.ui.page

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.bean.VodInfo
import com.github.avbox.osc.data.EpisodeTotals
import com.github.avbox.osc.data.PlaybackProgress
import com.github.avbox.osc.ui.components.VodPoster
import com.github.avbox.osc.ui.platform.horizontalDragScroll
import kotlin.math.roundToInt
import com.github.avbox.ui.resources.*
import org.jetbrains.compose.resources.stringResource

private val ContinueCardWidth = 110.dp

private val ContinuePosterCorner = 16.dp

@Composable
fun HomeContinueRow(
    items: List<VodInfo>,
    playedPercents: Map<String, Int>,
    episodeTotals: Map<String, Int>,
    modifier: Modifier = Modifier,
    horizontalInset: Dp = 16.dp,
    onOpenAll: () -> Unit,
    onOpenItem: (VodInfo) -> Unit,
) {
    if (items.isEmpty()) return
    Column(modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = horizontalInset,
                    end = (horizontalInset - 8.dp).coerceAtLeast(0.dp),
                    bottom = 8.dp,
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(Res.string.home_continue_watching),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            HomeCapsule(
                text = stringResource(Res.string.common_all),
                onClick = onOpenAll,
                trailingArrow = true,
            )
        }
        val rowState = rememberLazyListState()
        LazyRow(
            state = rowState,
            modifier = Modifier.horizontalDragScroll(rowState),
            contentPadding = PaddingValues(horizontal = horizontalInset),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(items, key = { it.sourceKey.orEmpty() + "|" + it.id.orEmpty() }) { item ->
                ContinueCard(
                    item = item,
                    totalEpisodes = episodeTotals[EpisodeTotals.key(item.sourceKey, item.id)],
                    playedPercent = playedPercents[PlaybackProgress.key(item.sourceKey, item.id)],
                    onClick = { onOpenItem(item) },
                )
            }
        }
    }
}

@Composable
private fun ContinueCard(
    item: VodInfo,
    totalEpisodes: Int?,
    playedPercent: Int?,
    onClick: () -> Unit,
) {
    val numberedEpisode = item.playNote.isNullOrEmpty() || EpisodeTotals.isNumberedEpisode(item.playNote)
    val episodeLabel = when {
        item.playNote.isNullOrEmpty() -> item.note ?: ""
        numberedEpisode -> stringResource(Res.string.history_episode_num, item.playIndex + 1)
        else -> item.playNote
    }
    val eps = if (numberedEpisode) {
        totalEpisodes ?: parseEpisodeTotal(item.note) ?: parseEpisodeTotal(item.state)
    } else {
        null
    }
    val fraction = playedPercent?.let { it / 100f }
        ?: eps?.let { total -> (item.playIndex + 1).coerceIn(1, total).toFloat() / total }
        ?: 0f
    Column(
        modifier = Modifier
            .width(ContinueCardWidth)
            .clickable(onClick = onClick),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f),
        ) {
            VodPoster(
                name = item.name,
                pic = item.pic,
                year = item.year,
                sourceKey = item.sourceKey,
                tmdbCacheOnly = true,
                altName = item.en,
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(ContinuePosterCorner)),
            )
            if (fraction > 0f) {
                val percent = (fraction * 100).roundToInt().coerceIn(1, 100)
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "$percent%",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = Color.White,
                        modifier = Modifier
                            .clip(RoundedCornerShape(percent = 50))
                            .background(Color.Black.copy(alpha = 0.55f))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                    // 内嵌圆角进度条：避开海报圆角，不压住卡片边缘
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .clip(RoundedCornerShape(percent = 50))
                            .background(Color.White.copy(alpha = 0.28f)),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(fraction.coerceIn(0f, 1f))
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(percent = 50))
                                .background(MaterialTheme.colorScheme.primary),
                        )
                    }
                }
            }
        }
        Text(
            text = item.name ?: "",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp),
        )
        if (episodeLabel.isNotEmpty()) {
            Text(
                text = episodeLabel,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
