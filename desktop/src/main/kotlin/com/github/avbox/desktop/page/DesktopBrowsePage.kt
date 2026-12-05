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
import androidx.compose.ui.unit.dp


import com.github.avbox.desktop.data.DesktopConfigRepository
import com.github.avbox.desktop.data.DesktopGraph
import com.github.avbox.desktop.data.DesktopSourceClient
import com.github.avbox.desktop.data.DesktopSourceClient.Outcome
import com.github.avbox.osc.bean.Movie
import com.github.avbox.osc.bean.MovieSort
import com.github.avbox.osc.bean.SourceBean
import com.github.avbox.osc.bean.VodInfo
import com.github.avbox.osc.data.CurrentSubscription
import com.github.avbox.osc.util.HistoryHelper
import com.github.avbox.osc.ui.page.HomeGridActions
import com.github.avbox.osc.ui.page.HomeGridLayout
import com.github.avbox.osc.ui.page.HomeGridState
import com.github.avbox.osc.ui.page.HomeScreen
import com.github.avbox.osc.ui.page.HomeScreenActions
import com.github.avbox.osc.ui.page.HomeScreenState
import com.github.avbox.osc.ui.page.Partition
import com.github.avbox.osc.ui.page.PartitionState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * 桌面端「首页」：与手机端同一个 `:ui` [HomeScreen]（hero 轮播 + 分类 + 分区横滑，
 * 窄窗口自动切网格版式），数据由 [DesktopBrowseController] 组装成契约。
 */
@Composable
fun DesktopBrowsePage(
    repo: DesktopConfigRepository,
    client: DesktopSourceClient,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    /** 播放页开关：供 MainShell 收起底部导航（否则导航浮层会压住播放控制条）。 */
    onPlayerOpenChange: (Boolean) -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val controller = remember(repo, client) { DesktopBrowseController(repo, client, scope) }
    var detailTarget by remember { mutableStateOf<DetailTarget?>(null) }
    var playerTarget by remember { mutableStateOf<PlayerLaunch?>(null) }
    var searchOpen by remember { mutableStateOf(false) }
    var configOpen by remember { mutableStateOf(false) }
    var partitionTarget by remember { mutableStateOf<MovieSort.SortData?>(null) }

    LaunchedEffect(playerTarget != null) { onPlayerOpenChange(playerTarget != null) }

    LaunchedEffect(repo, client) {
        if (!repo.loaded) repo.load(useCache = true)
        controller.ensureSource()
        // 继续观看：Room 历史流（与手机端同一套数据层；Room 流在 DB 变化时自动重发）
        DesktopGraph.historyRepository.observeVodRecords(CurrentSubscription.cid(), 8)
            .collect { records ->
                controller.continueWatching = if (HistoryHelper.isIncognito()) {
                    emptyList()
                } else {
                    records.sortedByDescending { it.updateTime }.take(HOME_CONTINUE_SHOW_COUNT)
                }
            }
    }

    fun openDetail(id: String?, sourceKey: String?, title: String?, pic: String?) {
        val source = sourceKey?.let { key -> controller.sources.firstOrNull { it.key == key } }
            ?: controller.source
            ?: return
        if (!id.isNullOrEmpty()) {
            detailTarget = DetailTarget(source, id, title.orEmpty(), pic)
        }
    }

    val player = playerTarget
    if (player != null) {
        // 播放页放在页面插槽内即可，但必须让 MainShell 把底部导航胶囊收起来
        // （否则控制条正好被导航玻璃带压住）。打开/关闭时通过 onPlayerOpenChange 通知上层。
        DesktopPlayerPage(
            client = player.client,
            source = player.source,
            playFlag = player.playFlag,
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
            fallbackPic = target.pic,
            contentPadding = contentPadding,
            onBack = { detailTarget = null },
            onPlay = { url, label, episodes, index, playFlag ->
                playerTarget = PlayerLaunch(url, label, episodes, index, client, target.source, playFlag)
            },
        )
        return
    }

    val partition = partitionTarget
    if (partition != null) {
        PartitionPage(
            controller = controller,
            sort = partition,
            onBack = { partitionTarget = null },
            onCardClick = { video -> openDetail(video.id, video.sourceKey, video.name, video.pic) },
        )
        return
    }

    HomeScreen(
        state = HomeScreenState(
            pageLoading = controller.pageLoading,
            sources = controller.sources,
            currentSource = controller.source,
            recState = controller.recState,
            recVideos = controller.recVideos,
            partitions = controller.homePartitions,
            sorts = controller.homeSorts,
            activeSortId = controller.activeSortId,
            sortLoadFailed = controller.sortLoadFailed,
            continueWatching = controller.continueWatching,
        ),
        actions = HomeScreenActions(
            onRefresh = { controller.refresh() },
            onRetrySort = { controller.refresh() },
            onSelectSort = controller::selectSort,
            onApplyFilter = controller::applyFilter,
            onLoadMorePartition = controller::loadMore,
            onRetryPartition = controller::retryPartition,
            onSwitchSource = controller::selectSource,
            onOpenSearch = { searchOpen = true },
            onSearchSimilar = { controller.search(it) },
            onOpenConfigManage = { configOpen = true },
            onOpenPartition = { sort ->
                controller.selectSort(sort.id.orEmpty())
                partitionTarget = sort
            },
            onOpenDetail = { id, sourceKey, title, picture -> openDetail(id, sourceKey, title, picture) },
            onOpenContinue = { vod -> openDetail(vod.id, vod.sourceKey, vod.name, vod.pic) },
            onCardClick = { video ->
                openDetail(video.id, video.sourceKey, video.name, video.pic)
            },
        ),
        contentPadding = contentPadding,
    )

    if (searchOpen) {
        SearchDialog(
            onDismiss = { searchOpen = false },
            onSearch = { keyword ->
                searchOpen = false
                controller.search(keyword)
            },
        )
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

private const val HOME_CONTINUE_SHOW_COUNT = 5

internal data class DetailTarget(
    val source: SourceBean,
    val videoId: String,
    val title: String,
    val pic: String? = null,
)

/** 详情页点剧集后启动内置播放的参数（url/标题/整季剧集列表/当前集下标/站点上下文）。 */
internal data class PlayerLaunch(
    val url: String,
    val title: String,
    val episodes: List<Pair<String, String>>,
    val index: Int,
    val client: DesktopSourceClient,
    val source: SourceBean,
    val playFlag: String?,
)

/** 单源搜索对话框（桌面没有独立搜索页，就地弹窗）。 */
@Composable
private fun SearchDialog(onDismiss: () -> Unit, onSearch: (String) -> Unit) {
    var keyword by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("搜索当前站点") },
        text = {
            OutlinedTextField(
                value = keyword,
                onValueChange = { keyword = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("关键词") },
            )
        },
        confirmButton = {
            Button(onClick = { onSearch(keyword.trim()) }, enabled = keyword.isNotBlank()) {
                Text("搜索")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/** 分区全量页：顶部返回 + 网格（筛选/翻页与首页同一套控制器逻辑）。 */
@Composable
private fun PartitionPage(
    controller: DesktopBrowseController,
    sort: MovieSort.SortData,
    onBack: () -> Unit,
    onCardClick: (Movie.Video) -> Unit,
) {
    LaunchedEffect(sort.id) { controller.selectSort(sort.id.orEmpty()) }
    val pullState = rememberPullToRefreshState()
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedButton(onClick = onBack) { Text("← 返回") }
            Text(
                sort.name ?: "",
                style = MaterialTheme.typography.titleMedium,
            )
        }
        val p = controller.partitions.firstOrNull { it.sort.id == sort.id }
        if (p == null) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(strokeWidth = 2.dp)
            }
        } else {
            HomeGridLayout(
                state = HomeGridState(
                    continueWatching = emptyList(),
                    playedPercents = emptyMap(),
                    episodeTotals = emptyMap(),
                    sorts = listOf(sort),
                    partitions = listOf(p),
                    sourceKey = controller.source,
                    sortLoadFailed = false,
                    activeSortId = sort.id,
                ),
                actions = HomeGridActions(
                    onSelectSort = {},
                    onRefresh = { controller.retryPartition(p) },
                    onApplyFilter = { pp, selection -> controller.applyFilter(pp, selection) },
                    onRetrySort = {},
                    onRetryPartition = { controller.retryPartition(it) },
                    onLoadMore = { controller.loadMore(it) },
                ),
                topPadding = 0.dp,
                contentPadding = PaddingValues(0.dp),
                pullState = pullState,
                onCardClick = onCardClick,
                onCardLongClick = {},
                onOpenRecords = {},
                onOpenContinue = {},
            )
        }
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
 * 把「源 + 分类 + 分页」映射成 :ui 首页契约需要的展示状态。
 *
 * 之所以不直接用 ViewModel：桌面端没有 ViewModel 层，
 * HomeScreen 只认 [HomeScreenState] / [HomeScreenActions]，这里做同样的组装即可。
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

    var pageLoading: Boolean by mutableStateOf(true)
        private set

    var error: String? by mutableStateOf(null)
        private set

    // --- 推荐位（hero） --------------------------------------------------

    var recState: PartitionState by mutableStateOf(PartitionState.Idle)
        private set

    var recVideos: List<Movie.Video> by mutableStateOf(emptyList())
        private set

    var recSortId: String? by mutableStateOf(null)
        private set

    /** 继续观看（Room 历史记录，与手机端同一套数据层）。 */
    var continueWatching: List<VodInfo> by mutableStateOf(emptyList())

    /** 首页分类胶囊 / 分区列表（排除推荐位分类，避免 hero 与分区重复）。 */
    val homeSorts: List<MovieSort.SortData>
        get() = sorts.filter { it.id != recSortId }

    val homePartitions: List<Partition>
        get() = partitions.filter { it.sort.id != recSortId }

    private var loadingKeys: MutableSet<String> = mutableSetOf()

    val apiUrl: String get() = repo.apiUrl

    fun clearError() {
        error = null
    }

    /** 换配置地址：写 KV → 强制拉取 → 回到首页源。 */
    fun switchConfig(url: String) {
        if (url.isEmpty()) return
        scope.launch {
            sortLoading = true
            pageLoading = true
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
                        // 少数源只下发推荐位、没有分类：整份内容挂到推荐位（hero + 推荐区）
                        val rec = outcome.value.list?.videoList.orEmpty()
                        if (rec.isEmpty()) {
                            sortLoadFailed = true
                            recState = PartitionState.Idle
                            recVideos = emptyList()
                            recSortId = null
                        } else {
                            sorts = emptyList()
                            partitions = emptyList()
                            activeSortId = null
                            recSortId = null
                            recState = PartitionState.Ready
                            recVideos = rec
                        }
                    } else {
                        val recSort = list.firstOrNull { it.id == "my0" } ?: list.firstOrNull()
                        recSortId = recSort?.id
                        loadRec(recSort)
                        sorts = list.filter { it.id != recSort?.id }
                        partitions = sorts.map {
                            Partition(it, PartitionState.Idle, emptyList(), Partition.FIRST_PAGE, 0)
                        }
                        activeSortId = sorts.firstOrNull()?.id
                        selectSort(sorts.firstOrNull()?.id.orEmpty())
                    }
                }
                is Outcome.Err -> {
                    sortLoadFailed = true
                    recState = PartitionState.Error
                    error = current.key + "：" + outcome.message
                }
            }
            sortLoading = false
            pageLoading = false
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

    fun retryPartition(partition: Partition) {
        loadPartition(partition, Partition.FIRST_PAGE, replace = true)
    }

    fun applyFilter(partition: Partition, selection: Map<String, String>) {
        partition.sort.filterSelect.clear()
        partition.sort.filterSelect.putAll(selection)
        loadPartition(partition, Partition.FIRST_PAGE, replace = true)
    }

    private fun loadRec(sort: MovieSort.SortData?) {
        val current = source
        if (current == null || sort == null) {
            recState = PartitionState.Idle
            recVideos = emptyList()
            return
        }
        recState = PartitionState.Loading
        scope.launch {
            when (val outcome = client.category(
                source = current,
                sortId = sort.id.orEmpty(),
                page = 1,
                filterSelect = HashMap(sort.filterSelect),
            )) {
                is Outcome.Ok -> {
                    val videos = outcome.value?.movie?.videoList.orEmpty()
                    recState = if (videos.isEmpty()) PartitionState.Empty else PartitionState.Ready
                    recVideos = videos
                }
                is Outcome.Err -> {
                    recState = PartitionState.Error
                    recVideos = emptyList()
                }
            }
        }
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
