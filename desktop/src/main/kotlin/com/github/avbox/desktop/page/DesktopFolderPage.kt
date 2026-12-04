package com.github.avbox.desktop.page

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.bean.Movie
import com.github.avbox.osc.ui.components.VodCard

/** 调试壳用：给分区页喂一组假数据，验证共享 VodCard 网格在桌面端渲染正常。 */
@Composable
fun DesktopFolderDemo() {
    val videos = remember {
        (1..24).map { i ->
            Movie.Video().apply {
                id = "demo-$i"
                name = "示例影片 $i"
                pic = ""
                note = if (i % 3 == 0) "已完结" else "更新至 ${i + 1} 集"
            }
        }
    }
    DesktopFolderPage(
        state = DesktopFolderUiState(title = "分区页示例（${videos.size} 部）", videos = videos),
        onNavigateBack = {},
        onVideoClick = {},
    )
}

/** 分区列表的展示状态（与上游 DesktopFolderController 的对外字段一致的最小集）。 */
data class DesktopFolderUiState(
    val title: String = "",
    val videos: List<Movie.Video> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
    val hasMore: Boolean = false,
    val loadingMore: Boolean = false,
)

private const val LoadMoreThreshold = 6

/**
 * 桌面分区页：网格展示某个分类/分区的影片列表，滚动到底自动加载下一页。
 * 与上游 DesktopFolderPage 职责一致，但不依赖上游的 DesktopFolderController（那边绑定了桌面端整套导航）。
 */
@Composable
fun DesktopFolderPage(
    state: DesktopFolderUiState,
    onNavigateBack: () -> Unit,
    onVideoClick: (Movie.Video) -> Unit,
    onVideoLongClick: (Movie.Video) -> Unit = {},
    onLoadMore: () -> Unit = {},
    gridState: LazyGridState = rememberLazyGridState(),
) {
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onNavigateBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
            }
            Text(
                text = state.title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            if (state.loading && state.videos.isEmpty()) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            }
        }

        val shouldLoadMore by remember(state.videos.size) {
            derivedStateOf {
                val last = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
                state.hasMore && !state.loadingMore &&
                    last >= state.videos.size - 1 - LoadMoreThreshold
            }
        }
        LaunchedEffect(shouldLoadMore) {
            if (shouldLoadMore) onLoadMore()
        }

        Box(Modifier.fillMaxSize()) {
            when {
                state.error != null && state.videos.isEmpty() -> {
                    Column(
                        Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(state.error, color = MaterialTheme.colorScheme.error)
                        TextButton(onClick = onLoadMore) { Text("重试") }
                    }
                }
                state.videos.isEmpty() && state.loading -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }
                state.videos.isEmpty() -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("暂无内容", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                else -> {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(160.dp),
                        state = gridState,
                        contentPadding = PaddingValues(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(state.videos, key = { it.id.orEmpty() + "|" + it.sourceKey.orEmpty() }) { video ->
                            VodCard(
                                video = video,
                                onClick = { onVideoClick(video) },
                                onLongClick = { onVideoLongClick(video) },
                            )
                        }
                        if (state.loadingMore) {
                            item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
                                Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
