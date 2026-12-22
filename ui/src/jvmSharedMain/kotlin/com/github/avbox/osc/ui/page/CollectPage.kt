package com.github.avbox.osc.ui.page

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.ui.WindowSize
import com.github.avbox.osc.ui.uniqueLazyKeys
import com.github.avbox.osc.ui.components.BackToTopEffect
import com.github.avbox.osc.ui.components.LoadState
import com.github.avbox.osc.ui.components.LoadStateBox
import com.github.avbox.osc.ui.components.SearchField
import com.github.avbox.osc.ui.components.VodPoster
import com.github.avbox.osc.ui.platform.PlatformLoadingIndicator
import com.github.avbox.ui.resources.*
import org.jetbrains.compose.resources.stringResource

/** 收藏列表的展示模型（Room 的 `VodCollect` 只在 Android 侧，桌面用这个）。 */
@Immutable
data class CollectRowModel(
    val id: Int,
    val cid: String?,
    val vodId: String?,
    val sourceKey: String?,
    val name: String?,
    val pic: String?,
)

/**
 * 收藏页（无状态）。打开动作里的「订阅源切换 / 找不到源时转搜索」属于平台策略，
 * 由调用方在 `onOpenItem` 里决定。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CollectTab(
    items: List<CollectRowModel>,
    loading: Boolean,
    placementAnim: Boolean,
    unavailableKeys: Set<String>,
    columns: Int,
    listState: LazyGridState,
    editMode: Boolean,
    selected: Set<Int>,
    onToggleSelected: (Int) -> Unit,
    onRequestDelete: (CollectRowModel) -> Unit,
    onOpenItem: (CollectRowModel) -> Unit,
    navStart: Dp,
    navBottom: Dp,
    /** 搜索词；配合 [onSearchQueryChange] 使用，只影响展示，不改动原始收藏。 */
    searchQuery: String = "",
    /** 非 null 时在列表上方渲染搜索框（如手机端记录页顶栏的搜索按钮）；null 表示本端不提供搜索。 */
    onSearchQueryChange: ((String) -> Unit)? = null,
) {
    BackToTopEffect(listState)
    val query = searchQuery.trim()
    val focusManager = LocalFocusManager.current
    val shownList = if (onSearchQueryChange != null && query.isNotEmpty()) {
        remember(items, query) { filterByName(items, query) { it.name } }
    } else {
        items
    }
    // 真的一条收藏都没有时仍显示「暂无收藏」，只有搜不到才提示搜索无结果
    val noSearchResult = query.isNotEmpty() && items.isNotEmpty() && shownList.isEmpty()

    // 搜索词一变就回到顶部：原地过滤会停在旧滚动位置，结果容易悬在半空
    LaunchedEffect(query) {
        if (query.isNotEmpty()) listState.animateScrollToItem(0)
    }

    when {
        loading -> Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = navBottom),
            contentAlignment = Alignment.Center,
        ) {
            PlatformLoadingIndicator(Modifier.size(64.dp))
        }

        else -> Column(modifier = Modifier.fillMaxSize()) {
            AnimatedVisibility(
                visible = onSearchQueryChange != null,
                enter = fadeIn(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) +
                    expandVertically(
                        expandFrom = Alignment.Top,
                        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                    ),
                exit = fadeOut(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) +
                    shrinkVertically(
                        shrinkTowards = Alignment.Top,
                        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                    ),
            ) {
                SearchField(
                    query = searchQuery,
                    onQueryChange = { onSearchQueryChange?.invoke(it) },
                    // 已是即时过滤，回车只负责收起键盘
                    onSearch = { focusManager.clearFocus() },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp + navStart, end = 16.dp, top = 4.dp, bottom = 4.dp),
                )
            }
            AnimatedContent(
                modifier = Modifier.weight(1f),
                targetState = shownList,
                contentKey = { it.isEmpty() },
                transitionSpec = {
                    fadeIn(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) togetherWith
                        fadeOut(animationSpec = spring(stiffness = Spring.StiffnessMediumLow))
                },
                label = "collectContent",
            ) { list ->
                if (list.isEmpty()) {
                    LoadStateBox(
                        state = LoadState.Empty,
                        emptyText = if (noSearchResult) {
                            stringResource(Res.string.search_no_result, query)
                        } else {
                            stringResource(Res.string.collect_empty)
                        },
                        errorText = "",
                        retryText = "",
                        emptyIconRes = Res.drawable.ic_empty_record,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(bottom = navBottom),
                    )
                } else {
                    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                        val gridColumns = WindowSize.gridColumns(
                            availableWidthDp = (maxWidth - 32.dp - navStart).value.toInt(),
                            minColumns = columns,
                        )
                        // 收藏列表按 id 当 key，重复 id 会让 Lazy 网格抛「Key was already used」
                        val itemKeys = remember(list) { list.uniqueLazyKeys { it.id.toString() } }
                        LazyVerticalGrid(
                            state = listState,
                            columns = GridCells.Fixed(gridColumns),
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(
                                start = 16.dp + navStart,
                                end = 16.dp,
                                top = 12.dp,
                                bottom = 8.dp + navBottom,
                            ),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            itemsIndexed(list, key = { index, _ -> itemKeys[index] }) { _, item ->
                                CollectCard(
                                    item = item,
                                    unavailable = item.sourceKey?.let { unavailableKeys.contains(it) } == true,
                                    editMode = editMode,
                                    selected = item.id in selected,
                                    modifier = Modifier.animateItem(
                                        fadeInSpec = spring(stiffness = Spring.StiffnessMediumLow),
                                        placementSpec = if (placementAnim) {
                                            spring(stiffness = Spring.StiffnessMediumLow)
                                        } else {
                                            null
                                        },
                                        fadeOutSpec = spring(stiffness = Spring.StiffnessMediumLow),
                                    ),
                                    onClick = {
                                        if (editMode) onToggleSelected(item.id) else onOpenItem(item)
                                    },
                                    onLongClick = {
                                        if (editMode) onToggleSelected(item.id) else onRequestDelete(item)
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 收藏搜索：按片名模糊匹配（忽略大小写），空词返回原列表。
 * 只做展示层过滤，不改动原始收藏，删除等逻辑仍按原列表的 id 走。
 * 展示模型与 Room 实体字段名不同，取名函数由调用方给。
 */
fun <T> filterByName(items: List<T>, query: String, nameOf: (T) -> String?): List<T> {
    val keyword = query.trim()
    if (keyword.isEmpty()) return items
    return items.filter { nameOf(it)?.contains(keyword, ignoreCase = true) == true }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CollectCard(
    item: CollectRowModel,
    unavailable: Boolean,
    editMode: Boolean,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .clip(RoundedCornerShape(16.dp))
                .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        ) {
            VodPoster(
                name = item.name,
                pic = item.pic,
                sourceKey = item.sourceKey,
                tmdbCacheOnly = true,
                modifier = Modifier.fillMaxSize(),
            )
            if (editMode) {
                SelectCircle(
                    selected = selected,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp),
                )
            }
            if (unavailable) {
                Text(
                    text = stringResource(Res.string.source_unavailable),
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                    maxLines = 1,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.error.copy(alpha = 0.85f))
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                )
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
    }
}
