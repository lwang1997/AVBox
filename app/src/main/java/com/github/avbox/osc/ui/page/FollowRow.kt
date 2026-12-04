package com.github.avbox.osc.ui.page

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProgressIndicatorDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.R
import com.github.avbox.osc.bean.FollowTmdbInfo
import com.github.avbox.osc.bean.VodInfo
import com.github.avbox.osc.data.EpisodeTotals
import com.github.avbox.osc.data.FollowDays
import com.github.avbox.osc.data.VodFollow
import com.github.avbox.osc.ui.components.AVBoxOptionMenuAction
import com.github.avbox.osc.ui.components.VodPoster
import com.github.avbox.osc.ui.components.WeekdayRes
import com.github.avbox.osc.ui.components.formatReminderTime
import com.github.avbox.osc.ui.components.joinedDaysText
import com.github.avbox.osc.ui.theme.SuccessGreen
import com.github.avbox.osc.ui.theme.cardContainer
import java.util.Locale
import kotlin.math.roundToInt
import com.github.avbox.ui.resources.*
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private val ScheduleIconSize = 16.dp

private val ScheduleTextIndent = 22.dp

private val FollowCardCorner = 22.dp

private val FollowPosterCorner = 12.dp

private val FollowStatusDotSize = 10.dp

private const val TmdbInfoSeparator = " · "

@Composable
private fun followTmdbText(info: FollowTmdbInfo, watchedEpisode: Int?): String? {
    val parts = ArrayList<String>(4)
    val status = when (info.status.lowercase(Locale.ROOT).trim()) {
        "returning series" -> stringResource(Res.string.following_tmdb_status_returning)
        "ended" -> stringResource(Res.string.following_tmdb_status_ended)
        "canceled" -> stringResource(Res.string.following_tmdb_status_canceled)
        "planned" -> stringResource(Res.string.following_tmdb_status_planned)
        "in production" -> stringResource(Res.string.following_tmdb_status_production)
        else -> info.status.trim()
    }
    if (status.isNotEmpty()) parts.add(status)
    if (watchedEpisode != null && watchedEpisode > 0) {
        parts.add(stringResource(Res.string.following_tmdb_watched, watchedEpisode))
    }
    if (info.displayUpdateEpisode > 0) {
        parts.add(stringResource(Res.string.following_tmdb_last, info.displayUpdateEpisode))
    }
    if (info.totalEpisodes > 0) {
        parts.add(stringResource(Res.string.following_tmdb_total, info.totalEpisodes))
    }
    return parts.joinToString(TmdbInfoSeparator).takeIf { it.isNotEmpty() }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FollowRow(
    follow: VodFollow,
    history: VodInfo?,
    totalEpisodes: Int?,
    siteTotal: Int?,
    playedPercent: Int?,
    watched: Boolean,
    editMode: Boolean,
    selected: Boolean,
    selectedDay: Int?,
    today: Int,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onWatchedChange: (Boolean) -> Unit,
    onRebind: () -> Unit,
    onReminderChange: (Boolean) -> Unit,
) {
    var progressEntered by rememberSaveable { mutableStateOf(false) }
    val days = FollowDays.decode(follow.updateDays)
    val daysText = if (days.isEmpty()) {
        ""
    } else {
        joinedDaysText(
            WeekdayRes.map { stringResource(it) },
            days,
            stringResource(Res.string.follow_days_separator),
        )
    }
    val hourText = formatReminderTime(follow.updateHour)
    val scopedDay = selectedDay?.takeIf { it in days }
    val scheduleBase = when {
        days.isEmpty() -> stringResource(Res.string.following_no_schedule)
        scopedDay == today -> stringResource(Res.string.following_update_today_time, hourText)
        scopedDay != null -> stringResource(
            R.string.following_update_time,
            stringResource(WeekdayRes[scopedDay]) + " " + hourText,
        )
        else -> stringResource(Res.string.following_update_days, daysText)
    }
    val scheduleText = if (follow.reminderEnabled) {
        scheduleBase
    } else {
        scheduleBase + stringResource(Res.string.follow_reminder_off_suffix)
    }
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(FollowCardCorner),
        color = MaterialTheme.colorScheme.cardContainer,
    ) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(FollowCardCorner))
                .combinedClickable(onClick = onClick, onLongClick = onLongClick)
                .padding(horizontal = 12.dp, vertical = 12.dp)
                .height(IntrinsicSize.Min),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .width(64.dp)
                    .aspectRatio(2f / 3f),
            ) {
                VodPoster(
                    name = follow.name,
                    pic = follow.pic,
                    sourceKey = follow.sourceKey,
                    tmdbCacheOnly = true,
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(FollowPosterCorner)),
                )
                if (editMode) {
                    SelectCircle(
                        selected = selected,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(6.dp),
                    )
                }
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = follow.name ?: "",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    val statusText = stringResource(
                        if (watched) R.string.following_watched else R.string.following_not_watched,
                    )
                    Box(
                        modifier = Modifier
                            .size(FollowStatusDotSize)
                            .clip(CircleShape)
                            .background(if (watched) SuccessGreen else MaterialTheme.colorScheme.error)
                            .semantics { contentDescription = statusText },
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    AVBoxOptionMenuAction(
                        options = listOf(
                            stringResource(Res.string.following_not_watched),
                            stringResource(Res.string.following_watched),
                            stringResource(Res.string.following_rebind_site),
                            stringResource(
                                if (follow.reminderEnabled) {
                                    R.string.follow_reminder_turn_off
                                } else {
                                    R.string.follow_reminder_turn_on
                                },
                            ),
                        ),
                        selectedIndex = if (watched) 1 else 0,
                        onSelect = { index ->
                            when (index) {
                                0 -> onWatchedChange(false)
                                1 -> onWatchedChange(true)
                                2 -> onRebind()
                                else -> onReminderChange(!follow.reminderEnabled)
                            }
                        },
                        contentDescription = stringResource(Res.string.player_menu_more),
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        painter = painterResource(Res.drawable.ic_follow_update_time),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(ScheduleIconSize),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = scheduleText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (days.isNotEmpty() && scopedDay == null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Spacer(modifier = Modifier.width(ScheduleTextIndent))
                        Text(
                            text = stringResource(Res.string.following_update_time, hourText),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                }
                val tmdbInfo = remember(follow.tmdbInfo) { FollowTmdbInfo.decode(follow.tmdbInfo) }
                val watchedEpisode = history?.playIndex?.plus(1)?.takeIf { it > 0 }
                val tmdbText = tmdbInfo?.let { followTmdbText(it, watchedEpisode) }
                if (tmdbText != null) {
                    Text(
                        text = tmdbText,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else if (siteTotal != null && siteTotal > 1) {
                    // 没有 TMDB 信息时用绑定站点的集数展示更新进度
                    Text(
                        text = stringResource(Res.string.following_tmdb_last, siteTotal),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                val eps = followEpisodeTotal(history, totalEpisodes)
                val episodeFraction = eps?.let { total ->
                    ((history?.playIndex ?: 0) + 1).coerceIn(1, total).toFloat() / total
                }
                val barProgress = playedPercent?.let { it / 100f } ?: episodeFraction ?: 0f
                val barColor = MaterialTheme.colorScheme.primary
                val progressAnim = remember {
                    Animatable(if (progressEntered) barProgress else 0f)
                }
                LaunchedEffect(barProgress) {
                    val spec = if (progressEntered) {
                        ProgressIndicatorDefaults.ProgressAnimationSpec
                    } else {
                        tween(PROGRESS_ENTER_DURATION_MS)
                    }
                    progressEntered = true
                    progressAnim.animateTo(barProgress, spec)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LinearProgressIndicator(
                        progress = { progressAnim.value },
                        modifier = Modifier
                            .weight(1f)
                            .height(5.dp),
                        color = barColor,
                        trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        drawStopIndicator = {},
                    )
                    val progressText = when {
                        history != null && eps != null -> stringResource(
                            R.string.history_episode_progress,
                            (history.playIndex + 1).coerceIn(1, eps),
                            eps,
                        )
                        playedPercent != null -> stringResource(Res.string.history_watched_percent, (barProgress * 100).roundToInt())
                        history == null -> stringResource(Res.string.following_not_watched)
                        else -> null
                    }
                    if (progressText != null) {
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = progressText,
                            style = MaterialTheme.typography.labelSmall,
                            color = barColor,
                        )
                    }
                }
            }
        }
    }
}

private fun followEpisodeTotal(history: VodInfo?, totalEpisodes: Int?): Int? {
    if (history == null) return null
    val numberedEpisode = history.playNote.isNullOrEmpty() || EpisodeTotals.isNumberedEpisode(history.playNote)
    if (!numberedEpisode) return null
    return totalEpisodes ?: parseEpisodeTotal(history.note) ?: parseEpisodeTotal(history.state)
}
