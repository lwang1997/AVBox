package com.github.avbox.osc.ui.page

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.bean.VodInfo
import com.github.avbox.osc.data.LineRule
import com.github.avbox.osc.data.LineRules
import com.github.avbox.osc.ui.DetailContentHost
import com.github.avbox.osc.ui.DetailHero
import com.github.avbox.osc.ui.DetailItemCard
import com.github.avbox.osc.ui.DetailItemWidth
import com.github.avbox.osc.ui.DetailLineManageSheet
import com.github.avbox.osc.ui.DoubanCommentsSection
import com.github.avbox.osc.ui.TmdbRecommendSection
import com.github.avbox.osc.ui.EpisodeRow
import com.github.avbox.osc.ui.SectionTitleIcon
import com.github.avbox.osc.ui.TmdbCastSection
import com.github.avbox.osc.ui.TmdbGenreSection
import com.github.avbox.osc.ui.components.FollowReminderSheet
import com.github.avbox.osc.ui.components.MediaBadgeRow
import com.github.avbox.osc.ui.platform.horizontalDragScroll
import com.github.avbox.osc.ui.removeHtmlTag
import com.github.avbox.osc.util.MediaBadges
import com.github.avbox.ui.resources.Res
import com.github.avbox.ui.resources.detail_line
import com.github.avbox.ui.resources.detail_line_manage
import com.github.avbox.ui.resources.detail_line_video_count
import com.github.avbox.ui.resources.detail_source
import com.github.avbox.ui.resources.ic_detail_line
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** Hero 滚动渐隐参考距离（px 换算由调用方完成）。 */
val HeroScrollFadeDistance = 300.dp

/** LazyList 滚动进度 → Hero 渐隐比例（0~1）。 */
fun heroScrollProgress(firstVisibleIndex: Int, firstVisibleOffset: Int, referencePx: Int): Float = when {
    firstVisibleIndex > 0 -> 1f
    firstVisibleIndex < 0 -> 0f
    referencePx <= 0 -> 0f
    else -> (firstVisibleOffset.toFloat() / referencePx).coerceIn(0f, 1f)
}

/**
 * 详情页内容区（Hero + 剧集 + 线路 + TMDB 区块），手机与桌面共用。
 *
 * 平台职责由参数注入：宿主状态走 [DetailContentHost]（app 的 DetailViewModel 直接实现），
 * 页面跳转（返回/搜索/音乐/投屏）走回调。
 */
@Composable
fun DetailContentScreen(
    host: DetailContentHost,
    info: VodInfo,
    displaySourceName: String,
    listState: LazyListState,
    onPosterPic: (String) -> Unit,
    onSeed: (Int?) -> Unit,
    onBack: () -> Unit,
    onSearch: (String) -> Unit,
    onMusic: () -> Unit,
    onCast: () -> Unit,
    /** 是否显示「投屏」按钮；桌面端无 DLNA 能力时传 false 隐藏。 */
    showCast: Boolean = true,
    /**
     * 列表底部留白。桌面端内容延伸到悬浮导航胶囊后面（glass 重叠模式），
     * 需要比手机端更大的底部留白，否则播放按钮/剧集会被导航带压住。
     */
    bottomContentPadding: androidx.compose.ui.unit.Dp = 32.dp,
) {
    val flags = info.seriesFlags.orEmpty()
    val lineRules by host.lineRules.collectAsState()
    val allFlagNames = remember(flags) { flags.mapNotNull { it.name }.filter { it.isNotEmpty() } }
    val visibleFlagNames = remember(allFlagNames, lineRules) {
        LineRules.orderedFlags(allFlagNames, lineRules)
    }
    var lineManageOpen by rememberSaveable { mutableStateOf(false) }
    val currentFlag = info.playFlag
    val episodes = info.seriesMap?.get(currentFlag).orEmpty()
    val playIndex = info.playIndex
    val collected by host.collected.collectAsState()
    val followRecord by host.followRecord.collectAsState()
    val followSuggestion by host.followSuggestion.collectAsState()
    var followScheduleOpen by rememberSaveable { mutableStateOf(false) }
    val saveFollowAndClose: (Set<Int>, Int, Boolean) -> Unit = { days, hour, enabled ->
        host.saveFollow(days, hour, enabled)
        followScheduleOpen = false
        host.clearFollowScheduleSuggestion()
    }

    val heroRollPaused by host.rollPaused.collectAsState()

    // 豆瓣评分/短评：源站自带 id 时免搜索直连，否则按片名 suggest 解析；同 key 只拉一次。
    val douban by host.douban.collectAsState()
    LaunchedEffect(info.name, info.year, info.doubanId, info.doubanScore) {
        host.ensureDouban(info.name, info.year, info.doubanId, info.doubanScore)
    }

    // 简介回退链：TMDB overview（Hero 内部优先）→ 源站简介 → 豆瓣简介。
    // 豆瓣简介只在 TMDB 已落定且无 overview 时启用，避免加载中先闪豆瓣再换 TMDB。
    val tmdbDetail by host.tmdbDetail.collectAsState()
    val tmdbSettled by host.tmdbDetailSettled.collectAsState()
    val sourceDescription = remember(info.des) { removeHtmlTag(info.des) }
    val description = sourceDescription?.takeIf { it.isNotBlank() }
        ?: tmdbDetail?.overview?.takeIf { it.isNotBlank() }
        ?: douban?.intro?.takeIf { it.isNotBlank() && tmdbSettled }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = bottomContentPadding),
    ) {
        item(key = "hero") {
            DetailHero(
                title = info.name ?: "TVBox",
                altTitle = info.en,
                picture = info.pic,
                year = info.year,
                area = info.area,
                type = info.type,
                note = info.note,
                description = description,
                collected = collected,
                followed = followRecord != null,
                onPosterPic = onPosterPic,
                onSeed = onSeed,
                onBack = onBack,
                onSearch = { onSearch(info.name.orEmpty()) },
                onPlay = { host.onPlayCapsuleRequested() },
                onMusic = onMusic,
                onCast = onCast,
                showCast = showCast,
                onCollect = { host.toggleCollect() },
                onDownload = { host.beginEpisodeDownloadSelect() },
                onFollow = {
                    host.requestFollowScheduleSuggestion()
                    followScheduleOpen = true
                },
                // 源站 JSON 自带的评分优先（零网络），接口回填兜底。
                doubanScore = info.doubanScore ?: douban?.score,
                vm = host,
                rollPaused = heroRollPaused,
            )
        }

        if (episodes.isNotEmpty()) {
            item(key = "episodes") {
                EpisodeRow(host, info, episodes, playIndex, currentFlag)
            }
        }

        if (flags.isNotEmpty()) {
            item(key = "flags") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 16.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
                    ) {
                        SectionTitleIcon(painterResource(Res.drawable.ic_detail_line))
                        Text(
                            text = stringResource(Res.string.detail_line),
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(start = 8.dp),
                        )
                        Spacer(Modifier.weight(1f))
                        Text(
                            text = stringResource(Res.string.detail_source, displaySourceName),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .padding(start = 12.dp)
                                .widthIn(max = 180.dp),
                        )
                        TextButton(onClick = { lineManageOpen = true }) {
                            Text(stringResource(Res.string.detail_line_manage))
                        }
                    }
                    val lineRowState = rememberLazyListState()
                    LazyRow(
                        state = lineRowState,
                        // 桌面端鼠标按下拖动滚动（Android 侧该修饰符是空实现）
                        modifier = Modifier.horizontalDragScroll(lineRowState),
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        itemsIndexed(visibleFlagNames, key = { i, f -> "${i}_$f" }) { _, flag ->
                            LineCard(
                                name = LineRules.displayName(flag, lineRules),
                                count = info.seriesMap?.get(flag)?.size ?: 0,
                                selected = flag == currentFlag,
                                onClick = { host.onFlagClick(flag) },
                                onLongClick = { lineManageOpen = true },
                            )
                        }
                    }
                }
            }
        }

        item(key = "tmdb_info") {
            TmdbCastSection(host, douban, info.name, info.en, info.year)
        }

        item(key = "tmdb_genres") {
            TmdbGenreSection(host, douban, info.name, info.en, info.year)
        }

        item(key = "tmdb_recommend") {
            TmdbRecommendSection(
                vm = host,
                name = info.name,
                altName = info.en,
                year = info.year,
                onClick = onSearch,
            )
        }

        item(key = "douban") {
            DoubanCommentsSection(douban = douban)
        }
    }

    if (followScheduleOpen) {
        FollowReminderSheet(
            initialDays = followRecord?.days?.takeIf { it.isNotEmpty() } ?: setOf(0),
            initialHour = followRecord?.hour ?: 21,
            initialEnabled = followRecord?.reminderEnabled ?: true,
            autoDays = followSuggestion?.days,
            showAutofillHint = followSuggestion?.fromTmdb == true,
            onDismissRequest = {
                followScheduleOpen = false
                host.clearFollowScheduleSuggestion()
            },
            onSave = saveFollowAndClose,
        )
    }

    if (lineManageOpen) {
        DetailLineManageSheet(
            flags = allFlagNames,
            rules = lineRules,
            onDismissRequest = { lineManageOpen = false },
            onChange = { rules -> host.saveLineRules(rules) },
            onRestore = {
                host.restoreLineRules()
                lineManageOpen = false
            },
        )
    }
}

@Composable
private fun LineCard(
    name: String,
    count: Int,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    DetailItemCard(
        selected = selected,
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = Modifier.width(DetailItemWidth),
    ) {
        Text(
            text = name,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        val badges = MediaBadges.detect(name)
        if (badges.isNotEmpty()) {
            MediaBadgeRow(
                badges = badges,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        Text(
            text = stringResource(Res.string.detail_line_video_count, count),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}
