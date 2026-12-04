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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.github.avbox.desktop.data.DesktopConfigRepository
import com.github.avbox.desktop.data.DesktopSourceClient
import com.github.avbox.desktop.data.DesktopSourceClient.Outcome
import com.github.avbox.osc.bean.Movie
import com.github.avbox.osc.bean.MovieSort
import com.github.avbox.osc.bean.SourceBean
import com.github.avbox.osc.bean.VodInfo
import com.github.avbox.osc.ui.page.HomeGridActions
import com.github.avbox.osc.ui.page.HomeGridLayout
import com.github.avbox.osc.ui.page.HomeGridState
import com.github.avbox.osc.ui.page.Partition
import com.github.avbox.osc.ui.page.PartitionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * 桌面端「浏览」页：真实的站点分类 + 网格，直接复用 `:ui` 的 [HomeGridLayout]。
 *
 * 手机侧 HomeGridLayout 的数据由 app 的 HomeViewModel 组装；桌面端没有 ViewModel 层，
 * 用 [DesktopBrowseController] 这个轻量状态持有者完成同样的「契约组装」工作，
 * 这样共享 UI 一行都不用改。
 */
@Composable
fun DesktopBrowsePage(
    repo: DesktopConfigRepository,
    client: DesktopSourceClient,
    contentPadding: PaddingValues = PaddingValues(0.dp),
) {
    val scope = rememberCoroutineScope()
    val controller = remember(repo, client) { DesktopBrowseController(repo, client, scope) }
    var detailTarget by remember { mutableStateOf<DetailTarget?>(null) }
    var playerTarget by remember { mutableStateOf<PlayerLaunch?>(null) }

    LaunchedEffect(repo, client) {
        if (!repo.loaded) repo.load(useCache = true)
        controller.ensureSource()
    }

    val player = playerTarget
    if (player != null) {
        DesktopPlayerPage(
            url = player.url,
            title = player.title,
            episodes = player.episodes,
            initialIndex = player.index,
            onClose = { playerTarget = null },
        )
        return
    }

    val target = detailTarget
    if (target != null) {
        DesktopDetailPage(
            client = client,
            source = target.source,
            videoId = target.videoId,
            fallbackTitle = target.title,
            onBack = { detailTarget = null },
            onPlay = { url, label, episodes, index ->
                playerTarget = PlayerLaunch(url, label, episodes, index)
            },
        )
        return
    }

    Column(modifier = Modifier.fillMaxSize()) {
        BrowseTopBar(
            controller = controller,
            onOpenSearch = { keyword -> controller.search(keyword) },
        )
        HorizontalDivider()
        val error = controller.error
        if (error != null) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    error,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                TextButton(onClick = { controller.clearError() }) { Text("知道了") }
            }
        }
        val pullState = rememberPullToRefreshState()
        Box(modifier = Modifier.fillMaxSize()) {
            HomeGridLayout(
                state = controller.gridState,
                actions = controller.actions,
                topPadding = 0.dp,
                contentPadding = contentPadding,
                pullState = pullState,
                onCardClick = { video ->
                    val source = controller.source
                    val id = video.id
                    if (source != null && !id.isNullOrEmpty()) {
                        detailTarget = DetailTarget(source, id, video.name.orEmpty())
                    }
                },
                onCardLongClick = {},
                onOpenContinue = { _: VodInfo -> },
            )
            if (controller.sortLoading) {
                CircularProgressIndicator(
                    modifier = Modifier.align(Alignment.TopEnd).padding(16.dp).size(20.dp),
                    strokeWidth = 2.dp,
                )
            }
        }
    }
}

private data class DetailTarget(val source: SourceBean, val videoId: String, val title: String)

/** 详情页点剧集后启动内置播放的参数（url/标题/整季剧集列表/当前集下标）。 */
private data class PlayerLaunch(
    val url: String,
    val title: String,
    val episodes: List<Pair<String, String>>,
    val index: Int,
)

@Composable
private fun BrowseTopBar(controller: DesktopBrowseController, onOpenSearch: (String) -> Unit) {
    var sourceMenu by remember { mutableStateOf(false) }
    var configOpen by remember { mutableStateOf(false) }
    var keyword by remember { mutableStateOf("") }
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box {
            OutlinedButton(onClick = { sourceMenu = true }) {
                Text(
                    controller.source?.let { it.name?.ifEmpty { it.key } ?: it.key } ?: "选择站点",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            DropdownMenu(expanded = sourceMenu, onDismissRequest = { sourceMenu = false }) {
                controller.sources.forEach { site ->
                    DropdownMenuItem(
                        text = { Text((site.name ?: site.key).orEmpty()) },
                        onClick = {
                            sourceMenu = false
                            controller.selectSource(site)
                        },
                    )
                }
            }
        }
        OutlinedTextField(
            value = keyword,
            onValueChange = { keyword = it },
            modifier = Modifier.weight(1f),
            singleLine = true,
            label = { Text("搜索当前站点") },
        )
        Button(
            onClick = { onOpenSearch(keyword.trim()) },
            enabled = keyword.isNotBlank() && controller.source != null,
        ) { Text("搜索") }
        OutlinedButton(onClick = { controller.refresh() }) { Text("刷新分类") }
        OutlinedButton(onClick = { configOpen = true }) { Text("配置") }
    }

    if (configOpen) {
        ConfigUrlDialog(
            current = controller.apiUrl,
            onDismiss = { configOpen = false },
            onConfirm = { url ->
                configOpen = false
                controller.switchConfig(url)
            },
        )
    }
}

/** 换配置地址：写入 KV 的 `api_url` 后重新拉取站点并刷新首页。 */
@Composable
private fun ConfigUrlDialog(current: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var text by remember { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("站点配置地址") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "写入 kv.properties 的 api_url，随后重新拉取站点列表。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("api_url") },
                    placeholder = { Text("http://host/sites.json") },
                )
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(text.trim()) }, enabled = text.isNotBlank()) { Text("保存并加载") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/**
 * 把「源 + 分类 + 分页」映射成 HomeGridLayout 需要的契约状态。
 *
 * 之所以不直接用 ViewModel：桌面端没有 lifecycle-viewmodel 依赖，
 * 而 HomeGridLayout 只认 [HomeGridState] / [HomeGridActions]，这里做同样的组装即可。
 */
class DesktopBrowseController(
    private val repo: DesktopConfigRepository,
    private val client: DesktopSourceClient,
    private val scope: CoroutineScope,
) {

    var sources: List<SourceBean> by mutableStateOf(emptyList())
        private set

    var source: SourceBean? by mutableStateOf(null)
        private set

    var sorts: List<MovieSort.SortData> by mutableStateOf(emptyList())
        private set

    var partitions: List<Partition> by mutableStateOf(emptyList())
        private set

    var activeSortId: String? by mutableStateOf(null)
        private set

    var sortLoadFailed: Boolean by mutableStateOf(false)
        private set

    var sortLoading: Boolean by mutableStateOf(false)
        private set

    var error: String? by mutableStateOf(null)
        private set

    private var loadingKeys: MutableSet<String> = mutableSetOf()

    val gridState: HomeGridState
        get() = HomeGridState(
            continueWatching = emptyList(),
            playedPercents = emptyMap(),
            episodeTotals = emptyMap(),
            sorts = sorts,
            partitions = partitions,
            sourceKey = source,
            sortLoadFailed = sortLoadFailed,
            activeSortId = activeSortId,
        )

    val actions: HomeGridActions = HomeGridActions(
        onSelectSort = { id -> selectSort(id) },
        onRefresh = { refresh() },
        onApplyFilter = { partition, selection -> applyFilter(partition, selection) },
        onRetrySort = { refresh() },
        onRetryPartition = { partition -> loadPartition(partition, Partition.FIRST_PAGE, replace = true) },
        onLoadMore = { partition -> loadMore(partition) },
    )

    fun clearError() {
        error = null
    }

    val apiUrl: String get() = repo.apiUrl

    /** 换配置地址：写 KV → 强制拉取 → 回到首页源。 */
    fun switchConfig(url: String) {
        if (url.isEmpty()) return
        scope.launch {
            sortLoading = true
            error = null
            repo.switchTo(url)
            val result = repo.loadFrom(url, useCache = false)
            sortLoading = false
            result.fold(
                onSuccess = { loaded ->
                    sources = loaded
                    source = repo.homeSource()
                    sorts = emptyList()
                    partitions = emptyList()
                    activeSortId = null
                    sortLoadFailed = false
                    loadingKeys.clear()
                    refresh()
                },
                onFailure = { error = "配置加载失败：" + it.message },
            )
        }
    }

    fun ensureSource() {
        sources = repo.sites()
        if (source == null) {
            source = repo.homeSource()
            source?.let { refresh() }
        }
    }

    fun selectSource(site: SourceBean) {
        if (source?.key == site.key) return
        source = site
        sorts = emptyList()
        partitions = emptyList()
        activeSortId = null
        sortLoadFailed = false
        error = null
        loadingKeys.clear()
        refresh()
    }

    fun refresh() {
        val current = source ?: return
        scope.launch {
            sortLoading = true
            sortLoadFailed = false
            when (val outcome = client.sorts(current)) {
                is Outcome.Ok -> {
                    val list = outcome.value.classes?.sortList.orEmpty().toList()
                    if (list.isEmpty()) {
                        // 少数源只下发推荐位、没有分类：造一个「推荐」分类把首页内容挂上去
                        val rec = outcome.value.list?.videoList.orEmpty()
                        if (rec.isEmpty()) {
                            sortLoadFailed = true
                        } else {
                            val only = MovieSort.SortData("", "推荐")
                            sorts = listOf(only)
                            partitions = listOf(
                                Partition(only, PartitionState.Ready, rec, Partition.FIRST_PAGE + 1, 1),
                            )
                            activeSortId = ""
                        }
                    } else {
                        sorts = list
                        partitions = list.map { Partition(it, PartitionState.Idle, emptyList(), Partition.FIRST_PAGE, 0) }
                        selectSort(list.first().id.orEmpty())
                    }
                }
                is Outcome.Err -> {
                    sortLoadFailed = true
                    error = current.key + "：" + outcome.message
                }
            }
            sortLoading = false
        }
    }

    fun selectSort(id: String) {
        activeSortId = id
        val partition = partitions.firstOrNull { it.sort.id == id } ?: return
        if (partition.state == PartitionState.Idle) {
            loadPartition(partition, Partition.FIRST_PAGE, replace = true)
        }
    }

    fun loadMore(partition: Partition) {
        if (!partition.hasMore) return
        if (partition.state == PartitionState.Loading) return
        loadPartition(partition, partition.nextPage, replace = false)
    }

    fun applyFilter(partition: Partition, selection: Map<String, String>) {
        partition.sort.filterSelect.clear()
        partition.sort.filterSelect.putAll(selection)
        loadPartition(partition, Partition.FIRST_PAGE, replace = true)
    }

    private fun loadPartition(partition: Partition, page: Int, replace: Boolean) {
        val current = source ?: return
        val key = (current.key ?: "") + "#" + partition.sort.id
        if (replace && page == Partition.FIRST_PAGE) {
            update(partition) { it.copy(state = PartitionState.Loading, videos = emptyList(), nextPage = page, maxPage = 0) }
        } else {
            update(partition) { it.copy(state = PartitionState.Loading) }
        }
        if (!loadingKeys.add(key)) return
        scope.launch {
            try {
                val outcome = client.category(
                    source = current,
                    sortId = partition.sort.id.orEmpty(),
                    page = page,
                    filterSelect = HashMap(partition.sort.filterSelect),
                )
                when (outcome) {
                    is Outcome.Ok -> {
                        val movie = outcome.value?.movie
                        val fresh = movie?.videoList.orEmpty()
                        val reportedMax = movie?.pagecount ?: 0
                        update(partition) { old ->
                            val merged = if (replace) fresh else old.videos + fresh
                            // 少数接口不下发 pagecount：翻到空页就认定到底，避免无限请求
                            val effectiveMax = when {
                                reportedMax > 0 -> reportedMax
                                !replace && fresh.isEmpty() -> page - 1
                                else -> 0
                            }
                            old.copy(
                                state = if (merged.isEmpty()) PartitionState.Empty else PartitionState.Ready,
                                videos = merged,
                                nextPage = page + 1,
                                maxPage = effectiveMax,
                            )
                        }
                    }
                    is Outcome.Err -> {
                        error = current.key + "：" + outcome.message
                        // 追加下一页失败不应把已经看到的列表清空
                        if (replace) {
                            update(partition) { it.copy(state = PartitionState.Error) }
                        } else {
                            update(partition) { it.copy(state = PartitionState.Ready, nextPage = partition.nextPage) }
                        }
                    }
                }
            } finally {
                loadingKeys.remove(key)
            }
        }
    }

    private fun update(partition: Partition, transform: (Partition) -> Partition) {
        partitions = partitions.map { if (it.sort === partition.sort) transform(it) else it }
    }

    // --- 搜索 ---------------------------------------------------------

    /** 单源搜索，结果直接覆盖到「搜索」伪分类上，复用同一个网格。 */
    fun search(keyword: String) {
        val current = source ?: return
        if (keyword.isEmpty()) return
        scope.launch {
            sortLoading = true
            error = null
            when (val outcome = client.search(current, keyword)) {
                is Outcome.Ok -> {
                    val videos = outcome.value?.movie?.videoList.orEmpty()
                    val pseudo = MovieSort.SortData("\u0000search", "搜索：" + keyword)
                    sorts = listOf(pseudo) + sorts.filter { it.id != "\u0000search" }
                    partitions = listOf(
                        Partition(
                            pseudo,
                            if (videos.isEmpty()) PartitionState.Empty else PartitionState.Ready,
                            videos,
                            Partition.FIRST_PAGE + 1,
                            1,
                        ),
                    ) + partitions.filter { it.sort.id != "\u0000search" }
                    activeSortId = pseudo.id
                }
                is Outcome.Err -> error = current.key + "：" + outcome.message
            }
            sortLoading = false
        }
    }
}

/** 详情页的剧集行（`线路 → 剧集`），从 [Movie.Video.urlBean] 展开。 */
fun Movie.Video.episodeLines(): List<Pair<String, List<Pair<String, String>>>> {
    val list = urlBean?.infoList.orEmpty()
    return list.map { info ->
        val flag = info.flag.orEmpty()
        val beans = info.beanList.orEmpty().map { (it.name ?: "") to (it.url ?: "") }
        flag to beans
    }
}
