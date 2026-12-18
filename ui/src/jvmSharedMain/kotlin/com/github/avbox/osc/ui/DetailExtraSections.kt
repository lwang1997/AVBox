package com.github.avbox.osc.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.github.avbox.osc.bean.DoubanComment
import com.github.avbox.osc.bean.DoubanSubjectInfo
import com.github.avbox.osc.bean.TmdbRecommendation
import com.github.avbox.osc.ui.platform.PlatformNavigator
import com.github.avbox.osc.ui.platform.horizontalDragScroll
import com.github.avbox.osc.util.TmdbImages
import com.github.avbox.ui.resources.Res
import com.github.avbox.ui.resources.detail_douban_comments
import com.github.avbox.ui.resources.detail_douban_open
import com.github.avbox.ui.resources.detail_douban_useful
import com.github.avbox.ui.resources.detail_recommend
import com.github.avbox.ui.resources.ic_detail_recommend
import com.github.avbox.ui.resources.ic_tab_collect
import com.github.avbox.ui.resources.ic_tab_collect_filled
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

private val RecommendCardWidth = 108.dp

private val CommentCardWidth = 300.dp

/**
 * 评论卡定高：星级行条件渲染 + 正文 1~5 行会让卡片高矮不一，
 * LazyRow 又按可见卡最大高度撑开，横滑时最高卡进出可视区整页上下跳。
 * 200dp 留了字号放大的余量，正文用 weight 精确填满剩余空间，任何字号下都不溢出。
 */
private val CommentCardHeight = 200.dp

private val CommentAvatarSize = 32.dp

private const val CommentMaxLines = 5

/** 与 DetailHero 的评分星同色（amber 500）。 */
private val CommentStarColor = Color(0xFFFFC107)

/** 豆瓣图片防盗链：不带 Referer 会回 418，图片加载器解析该后缀转成请求头（两端同一套）。 */
private const val DOUBAN_REFERER_SUFFIX = "@Referer=https://movie.douban.com/"

/**
 * 详情页「猜你喜欢」区块：TMDB /recommendations 横滑海报。
 *
 * 数据经 [DetailTmdbHost.ensureTmdbRecommendations] 拉取（带 KV 缓存）；
 * 点击跳搜索页——TMDB 推荐没有源站 vodId，无法直接开详情，交给搜索结果页选源。
 */
@Composable
fun TmdbRecommendSection(
    vm: DetailTmdbHost,
    name: String?,
    altName: String?,
    year: Int,
    onClick: (String) -> Unit,
) {
    val recommendations by vm.tmdbRecommendations.collectAsState()
    LaunchedEffect(vm, name, altName, year) {
        vm.ensureTmdbRecommendations(name, altName, year)
    }
    val items = recommendations ?: return
    if (items.isEmpty()) return
    Column(modifier = Modifier.fillMaxWidth().padding(top = 16.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
        ) {
            SectionTitleIcon(painterResource(Res.drawable.ic_detail_recommend))
            Text(
                text = stringResource(Res.string.detail_recommend),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(start = 8.dp),
            )
        }
        val recommendState = rememberLazyListState()
        LazyRow(
            state = recommendState,
            // 桌面端鼠标按下拖动滚动（Android 侧该修饰符是空实现）
            modifier = Modifier.horizontalDragScroll(recommendState),
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(items, key = { "${it.mediaType}_${it.id}" }) { item ->
                RecommendCard(item, onClick = { onClick(item.title) })
            }
        }
    }
}

@Composable
private fun RecommendCard(item: TmdbRecommendation, onClick: () -> Unit) {
    Column(
        modifier = Modifier.width(RecommendCardWidth).clickable(onClick = onClick),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .clip(RoundedCornerShape(10.dp))
                // 图片缺失/未加载时这里必须和普通卡片一样是毛玻璃，不能只剩半透明灰片
                .detailGlassBackdrop(RoundedCornerShape(10.dp))
                .detailGlassSheen(RoundedCornerShape(10.dp)),
        ) {
            AsyncImage(
                model = TmdbImages.imageUrl(item.posterPath, large = false),
                contentDescription = item.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            if (item.year > 0) {
                Text(
                    text = item.year.toString(),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.7f))
                        .padding(horizontal = 6.dp, vertical = 1.dp),
                )
            }
        }
        Text(
            text = item.title,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        )
    }
}

/**
 * 详情页「豆瓣短评」区块：横滑评论卡 + 「在豆瓣打开」外链。
 *
 * 只在解析出豆瓣条目 id 时渲染（[DoubanSubjectInfo.subjectId] 非空）；
 * 状态经 [DetailContentHost.ensureDouban] 拉取（源站自带 id 时免搜索）。
 */
@Composable
fun DoubanCommentsSection(
    douban: DoubanSubjectInfo?,
) {
    if (douban == null || douban.subjectId.isEmpty()) return
    val subjectUrl = "https://movie.douban.com/subject/${douban.subjectId}/"
    Column(modifier = Modifier.fillMaxWidth().padding(top = 16.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
        ) {
            SectionTitleIcon(painterResource(Res.drawable.ic_tab_collect))
            Text(
                text = stringResource(Res.string.detail_douban_comments),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(start = 8.dp),
            )
            Spacer(Modifier.weight(1f))
            Text(
                text = stringResource(Res.string.detail_douban_open) + " ↗",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { PlatformNavigator.openUrl(subjectUrl) }
                    .padding(horizontal = 4.dp, vertical = 2.dp),
            )
        }
        if (douban.comments.isNotEmpty()) {
            val commentsState = rememberLazyListState()
            LazyRow(
                state = commentsState,
                // 桌面端鼠标按下拖动滚动（Android 侧该修饰符是空实现）
                modifier = Modifier.horizontalDragScroll(commentsState),
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(douban.comments, key = { it.date + it.author + it.content.take(24) }) { comment ->
                    CommentCard(comment)
                }
            }
        }
    }
}

@Composable
private fun CommentCard(comment: DoubanComment) {
    Column(
        modifier = Modifier
            .width(CommentCardWidth)
            .height(CommentCardHeight)
            .detailGlass(RoundedCornerShape(14.dp))
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(CommentAvatarSize)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest),
            ) {
                if (comment.avatar.isNotEmpty()) {
                    AsyncImage(
                        model = comment.avatar + DOUBAN_REFERER_SUFFIX,
                        contentDescription = comment.author,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            Column(modifier = Modifier.padding(start = 10.dp).weight(1f)) {
                Text(
                    text = comment.author,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val meta = listOfNotNull(
                    comment.date.takeIf { it.isNotEmpty() },
                    comment.usefulCount.takeIf { it > 0 }?.let {
                        stringResource(Res.string.detail_douban_useful, it)
                    },
                ).joinToString(" · ")
                if (meta.isNotEmpty()) {
                    Text(
                        text = meta,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        // 星级行恒定占位：无评分（rating 为 null）的评论也留白，正文起始线对齐。
        Row(
            modifier = Modifier.padding(top = 8.dp).height(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (comment.starCount > 0) {
                repeat(5) { index ->
                    Icon(
                        painter = painterResource(
                            if (index < comment.starCount) {
                                Res.drawable.ic_tab_collect_filled
                            } else {
                                Res.drawable.ic_tab_collect
                            },
                        ),
                        contentDescription = null,
                        tint = if (index < comment.starCount) {
                            CommentStarColor
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                        },
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }
        Text(
            text = comment.content,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.9f),
            maxLines = CommentMaxLines,
            overflow = TextOverflow.Ellipsis,
            lineHeight = 20.sp,
            // weight 让正文恰好填满定高卡片的剩余空间：短评再短卡片也不缩，字号放大时少显示几行而不溢出。
            modifier = Modifier.weight(1f).padding(top = 8.dp),
        )
    }
}
