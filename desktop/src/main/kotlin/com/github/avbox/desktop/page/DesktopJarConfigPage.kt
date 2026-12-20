package com.github.avbox.desktop.page

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.avbox.desktop.AndroidUiHost
import com.github.avbox.desktop.data.DesktopConfigRepository
import com.github.avbox.desktop.data.DesktopJarConfigCenter
import com.github.avbox.desktop.data.DesktopSourceClient
import com.github.avbox.osc.bean.Movie
import com.github.avbox.osc.bean.MovieSort
import com.github.avbox.osc.bean.SourceBean
import com.github.avbox.osc.ui.components.TopBarActionBox
import com.github.avbox.osc.ui.page.HomeGridActions
import com.github.avbox.osc.ui.page.HomeGridLayout
import com.github.avbox.osc.ui.page.HomeGridState
import com.github.avbox.osc.ui.page.HomeScreen
import com.github.avbox.osc.ui.page.HomeScreenActions
import com.github.avbox.osc.ui.page.HomeScreenState
import com.github.avbox.osc.ui.page.Partition
import com.github.avbox.osc.ui.page.PartitionState
import com.github.avbox.ui.resources.Res
import com.github.avbox.ui.resources.common_back
import com.github.avbox.ui.resources.ic_arrow_left
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/**
 * 桌面端打开订阅里的「配置 • 中心」源（jar 里 `csp_Config`）。
 *
 * 版式与手机端一致，都用 [HomeScreen]：顶栏源胶囊 + 「全部分类」胶囊 + 每个分组一屏卡片
 * （图标 + 名称 + 当前值）。数据全部来自 jar 的 `homeContent` / `categoryContent`。
 *
 * 点分类胶囊或分组标题右侧的「全部」→ 进该分类的网格页（[HomeGridLayout]），返回回到分组首页。
 * 点某张卡片不打开详情，而是调 jar 的 `detailContent(id)`，让 jar 自己弹 Android 对话框。
 */
@Composable
fun DesktopJarConfigPage(
    repo: DesktopConfigRepository,
    client: DesktopSourceClient,
    sources: List<SourceBean> = emptyList(),
    contentPadding: PaddingValues = PaddingValues(0.dp),
    onBack: () -> Unit,
    onSwitchSource: (SourceBean) -> Unit = { onBack() },
) {
    val site = remember(repo) { repo.configCenterSite() }
    val center = remember(site, client) { site?.let { DesktopJarConfigCenter(client, it) } }
    val scope = rememberCoroutineScope()

    var sorts by remember { mutableStateOf<List<MovieSort.SortData>>(emptyList()) }
    var partitions by remember { mutableStateOf<List<Partition>>(emptyList()) }
    var activeSortId by remember { mutableStateOf<String?>(null) }
    /** 非空表示正在看某个分类的全部项（网格页）。 */
    var openSortId by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var reload by remember { mutableStateOf(0) }
    // 配置项改完后 jar 会关掉自己的弹窗，这里重新拉一遍让卡片上的当前值跟着变
    val dismissTick by AndroidUiHost.dismissTick.collectAsState()

    LaunchedEffect(center, reload) {
        val c = center ?: return@LaunchedEffect
        loading = true
        val loaded = withContext(Dispatchers.IO) {
            val categories = c.categories()
            categories.map { category ->
                val sort = MovieSort.SortData().apply {
                    id = category.id
                    name = category.name
                }
                sort to c.items(category.id)
            }
        }
        sorts = loaded.map { it.first }
        partitions = loaded.map { (sort, items) ->
            val videos = items.map { item ->
                Movie.Video().apply {
                    id = item.id
                    name = item.name
                    note = item.remark
                    pic = item.pic
                    sourceKey = site?.key
                }
            }
            Partition(
                sort = sort,
                state = if (videos.isEmpty()) PartitionState.Empty else PartitionState.Ready,
                videos = videos,
                nextPage = 2,
                maxPage = 1,
            )
        }
        if (activeSortId == null) activeSortId = sorts.firstOrNull()?.id
        if (openSortId != null && sorts.none { it.id == openSortId }) openSortId = null
        loading = false
    }

    LaunchedEffect(dismissTick) {
        if (dismissTick <= 0) return@LaunchedEffect
        delay(200)
        reload++
    }

    fun openItem(id: String?) {
        val target = id.orEmpty()
        if (target.isEmpty()) return
        scope.launch(Dispatchers.IO) { center?.openItem(target) }
    }

    // 分类全部项：网格页（与手机端「全部」子页同版式）
    val openSort = openSortId
    if (openSort != null) {
        val partition = partitions.firstOrNull { it.sort.id == openSort }
        val pullState = rememberPullToRefreshState()
        // 顶栏自己画：桌面端这一页必须始终有一个看得见的返回入口
        Column(Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(64.dp)
                    .padding(start = 6.dp, end = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // 与详情页/分区页同一个返回按钮组件，风格保持一致
                TopBarActionBox(
                    iconRes = Res.drawable.ic_arrow_left,
                    contentDescription = stringResource(Res.string.common_back),
                    onClick = { openSortId = null },
                )
                Text(
                    text = partition?.sort?.name.orEmpty(),
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
            HomeGridLayout(
                state = HomeGridState(
                    continueWatching = emptyList(),
                    playedPercents = emptyMap(),
                    episodeTotals = emptyMap(),
                    sorts = sorts,
                    partitions = partitions,
                    sourceKey = site,
                    sortLoadFailed = false,
                    activeSortId = openSort,
                ),
                actions = HomeGridActions(
                    onSelectSort = { openSortId = it },
                    onRefresh = { reload++ },
                    onApplyFilter = { _, _ -> },
                    onRetrySort = { reload++ },
                    onRetryPartition = { reload++ },
                    // 配置中心项一次性全量加载（nextPage=2/maxPage=1 → hasMore=false），不会触发
                    onLoadMore = { },
                ),
                topPadding = 0.dp,
                contentPadding = contentPadding,
                pullState = pullState,
                onCardClick = { video -> openItem(video.id) },
                // 配置项没有「收藏/搜相似」语义，长按与点击一致：直接打开该配置项
                onCardLongClick = { video -> openItem(video.id) },
                // 配置中心页不显示「继续观看」行（continueWatching 为空），不会触发
                onOpenContinue = { },
            )
        }
        return
    }

    HomeScreen(
        state = HomeScreenState(
            pageLoading = loading,
            sources = sources,
            currentSource = site,
            recState = PartitionState.Empty,
            partitions = partitions,
            sorts = sorts,
            activeSortId = activeSortId,
        ),
        actions = HomeScreenActions(
            onRefresh = { reload++ },
            onRetrySort = { reload++ },
            onSelectSort = { activeSortId = it },
            onSwitchSource = { picked ->
                if (picked.api.orEmpty().contains("csp_Config", ignoreCase = true)) {
                    reload++
                } else {
                    onSwitchSource(picked)
                }
            },
            onSwitchSubscribe = { onBack() },
            onOpenConfigManage = { onBack() },
            // 分类胶囊 / 分组右上角「全部」→ 进该分类的网格页
            onOpenPartition = { sort -> sort.id?.let { openSortId = it } },
            onCardClick = { video -> openItem(video.id) },
        ),
        contentPadding = contentPadding,
    )
}
