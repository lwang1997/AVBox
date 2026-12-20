package com.github.avbox.desktop.page

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import com.github.avbox.osc.ui.platform.PlatformLoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp


import com.github.avbox.desktop.data.DesktopConfigRepository
import com.github.avbox.desktop.data.DesktopGraph
import com.github.avbox.desktop.data.DesktopSiteHealth
import com.github.avbox.desktop.data.DesktopSourceClient
import com.github.avbox.desktop.data.DesktopSourceClient.Outcome
import com.github.avbox.osc.bean.Movie
import com.github.avbox.osc.bean.MovieSort
import com.github.avbox.osc.bean.SourceBean
import com.github.avbox.osc.bean.VodInfo
import com.github.avbox.osc.data.CurrentSubscription
import com.github.avbox.osc.data.EpisodeTotals
import com.github.avbox.osc.data.PlaybackProgress
import com.github.avbox.osc.net.SearchSettings
import com.github.avbox.osc.util.ApiLineSignal
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.HistoryHelper
import com.github.avbox.osc.util.KV
import com.github.avbox.osc.util.KVKeys
import kotlinx.coroutines.flow.combine
import com.github.avbox.osc.util.SearchSettingsState
import com.github.avbox.osc.util.SearchVariants
import com.github.avbox.osc.util.SiteManageRules
import com.github.avbox.osc.ui.DetailResponseGuard
import com.github.avbox.osc.ui.components.AppTopBarScaffold
import com.github.avbox.osc.ui.components.TopBarActionBox
import com.github.avbox.osc.ui.components.VodCardMenu
import com.github.avbox.osc.ui.page.HOME_HERO_VIDEO_COUNT
import com.github.avbox.osc.ui.page.HomeGridActions
import com.github.avbox.osc.ui.page.HomeGridLayout
import com.github.avbox.osc.ui.page.HomeGridState
import com.github.avbox.osc.ui.page.HomeScreen
import com.github.avbox.osc.ui.page.HomeScreenActions
import com.github.avbox.osc.ui.page.HomeScreenState
import com.github.avbox.osc.ui.page.HomeSubscribeOption
import com.github.avbox.osc.ui.page.Partition
import com.github.avbox.osc.ui.page.PartitionState
import com.github.avbox.osc.ui.page.SiteManageUiState
import com.github.avbox.osc.ui.platform.PlatformToast
import com.github.avbox.ui.resources.Res
import com.github.avbox.ui.resources.common_back
import com.github.avbox.ui.resources.common_filter
import com.github.avbox.ui.resources.home_recommend
import com.github.avbox.ui.resources.ic_arrow_left
import com.github.avbox.ui.resources.ic_filter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.jetbrains.compose.resources.stringResource
import org.json.JSONObject

/**
 * 桌面端「首页」：与手机端同一个 `:ui` [HomeScreen]（hero 轮播 + 分类 + 分区横滑，
 * 窄窗口自动切网格版式），数据由 [DesktopBrowseController] 组装成契约。
 */
@Composable
fun DesktopBrowsePage(
    repo: DesktopConfigRepository,
    client: DesktopSourceClient,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    /** 二级页面（详情/分区）开关：进入后隐藏左侧 tab 栏，让内容铺满窗口。 */
    onSecondaryOpenChange: (Boolean) -> Unit = {},
    /** 详情页开关：与原版一致，详情内容从窗口顶部开始（背幕铺到标题栏下）。 */
    onDetailOpenChange: (Boolean) -> Unit = {},
    /** 首页 hero 是否正在展示：桌面端据此把 hero 画面沉浸到自绘标题栏下面。 */
    onHomeVisibleChange: (Boolean) -> Unit = {},
    /** 「继续观看」区的「全部」：切到观看记录 tab。 */
    onOpenRecords: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val controller = remember(repo, client) { DesktopBrowseController(repo, client, scope) }
    val searchController = remember(client, controller) {
        DesktopSearchController(
            client = client,
            scope = scope,
            sourcesProvider = { controller.sources },
            pickedProvider = { controller.searchPickedKeys },
        )
    }
    // 继续观看卡片的角标：播放进度是共享 StateFlow；集数快照不是流，随列表变化重取
    val playedPercents by PlaybackProgress.percents.collectAsState()
    // 站点健康：真实请求 + 源抽屉打开时的低并发补查，抽屉里的徽标实时更新
    val sourceHealth by DesktopSiteHealth.results.collectAsState()
    val episodeTotals = remember(controller.continueWatching) { EpisodeTotals.snapshot() }
    var detailTarget by remember { mutableStateOf<DetailTarget?>(null) }
    var searchOpen by remember { mutableStateOf(false) }
    var searchPartitionTarget by remember { mutableStateOf<SearchPartitionTarget?>(null) }
    // 推荐区「全部」：复用搜索分区的全量网格页展示完整推荐列表
    var recommendOpen by remember { mutableStateOf(false) }
    var configOpen by remember { mutableStateOf(false) }
    // 「配置 • 中心」源：桌面端不渲染它的分类/详情（全是 Android 弹窗），直接进原生配置页
    var jarConfigSource by remember { mutableStateOf<SourceBean?>(null) }
    var partitionTarget by remember { mutableStateOf<MovieSort.SortData?>(null) }

    val secondaryOpen = detailTarget != null || partitionTarget != null || searchOpen || recommendOpen
    LaunchedEffect(secondaryOpen) { onSecondaryOpenChange(secondaryOpen) }
    LaunchedEffect(detailTarget != null) { onDetailOpenChange(detailTarget != null) }
    DisposableEffect(Unit) {
        onDispose {
            onSecondaryOpenChange(false)
            onDetailOpenChange(false)
        }
    }

    // 配置管理页换源/删源后通过 ApiLineSignal 通知这里重新装载（各 tab 常驻分页，不会自动重建）。
    LaunchedEffect(repo, client) {
        var first = true
        ApiLineSignal.version.collect {
            if (first) {
                first = false
            } else {
                controller.reloadConfig()
            }
        }
    }

    LaunchedEffect(repo, client) {
        if (!repo.loaded) repo.load(useCache = true)
        controller.ensureSource()
        // 继续观看：Room 历史流（与手机端同一套数据层；Room 流在 DB 变化时自动重发）
        // 叠加站点管理状态：被隐藏 / 受密码保护且锁定的站点，其观看记录一并隐藏
        combine(
            DesktopGraph.historyRepository.observeVodRecords(CurrentSubscription.cid(), Int.MAX_VALUE),
            SiteManageRules.version,
        ) { records, _ -> records }
            .collect { records ->
                controller.continueWatching = if (HistoryHelper.isIncognito()) {
                    emptyList()
                } else {
                    val apiUrl = repo.apiUrl
                    // 历史记录在写入时已按设置上限（30/50/100）裁剪，这里取全部即可；
                    // UI 用 LazyRow 懒加载，不受条数影响
                    records
                        .filterNot { SiteManageRules.isSiteHidden(apiUrl, it.sourceKey) }
                        .sortedByDescending { it.updateTime }
                }
            }
    }

    fun openDetail(id: String?, sourceKey: String?, title: String?, pic: String?) {
        val source = sourceKey?.let { key -> controller.sources.firstOrNull { it.key == key } }
            ?: controller.source
            ?: return
        // 「配置 • 中心」（csp_Config）的分类都是 Android 弹窗式配置项，桌面没有那套控件，
        // 点进去只会 NoClassDefFoundError；直接进桌面原生的配置中心页。
        if (isConfigCenterSource(source)) {
            jarConfigSource = source
            return
        }
        if (!id.isNullOrEmpty()) {
            detailTarget = DetailTarget(source, id, title.orEmpty(), pic)
        }
    }

    /**
     * 列表项带 `video.action` 时执行 jar 的 action（云盘配置卡「登入自己 / 清除缓存」、
     * 备份、关于这类按钮），而不是进详情页。
     *
     * 与手机端一致：返回 JSON 只消费 `msg`（`HomeViewModel` 的 actionMessages），
     * 执行完刷新当前列表（`PartitionListViewModel` 收到 actionResult 后 refresh）。
     */
    fun runAction(video: Movie.Video, refresh: () -> Unit) {
        val action = video.action.orEmpty()
        if (action.isEmpty()) return
        val site = video.sourceKey?.let { key -> controller.sources.firstOrNull { it.key == key } }
            ?: controller.source
        if (site == null) {
            PlatformToast.show("源未加载，无法执行该操作")
            return
        }
        scope.launch {
            when (val outcome = client.action(site, action)) {
                is Outcome.Err -> PlatformToast.show(outcome.message)
                is Outcome.Ok -> actionMessage(outcome.value)?.let { PlatformToast.show(it) }
            }
            refresh()
        }
    }

    /** 带片名进独立搜索页（索引型源 / 无详情 id 的卡片走这条）。 */
    fun searchByTitle(title: String) {
        val keyword = title.trim()
        if (keyword.isEmpty()) return
        detailTarget = null
        searchOpen = true
        searchController.search(keyword)
    }

    /** 卡片点击统一入口：`video.action` 优先，索引型源跳搜索，其余照旧进详情。 */
    fun openVideo(video: Movie.Video, refresh: () -> Unit) {
        val site = video.sourceKey?.let { key -> controller.sources.firstOrNull { it.key == key } }
            ?: controller.source
        // 配置中心源的设置项走原生配置页（由它转发 jar 的 detailContent），不在这里执行 action
        if (site != null && isConfigCenterSource(site)) {
            jarConfigSource = site
            return
        }
        if (!video.action.isNullOrEmpty()) {
            runAction(video, refresh)
            return
        }
        // 索引型源（如「豆瓣 • 首页」：卡片 id 是 `msearch:片名`，条目本身没有可播详情）
        // 与手机端 VodCardAction 同口径：点卡片直接带片名跳多源搜索，不进必然为空的详情页。
        if (site?.isIndexSource == true ||
            DetailResponseGuard.isUnloadableTarget(video.id.orEmpty(), site == null)
        ) {
            searchByTitle(video.name.orEmpty())
            return
        }
        openDetail(video.id, video.sourceKey, video.name, video.pic)
    }

    jarConfigSource?.let { configSite ->
        DesktopJarConfigPage(
            repo = repo,
            client = client,
            sources = controller.sources,
            contentPadding = contentPadding,
            onBack = { jarConfigSource = null },
            onSwitchSource = { picked ->
                jarConfigSource = null
                controller.selectSource(picked)
            },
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
            onPlay = { url, label, episodes, index, playFlag, vodInfo, music ->
                DesktopPlayerLauncher.open(
                    PlayerLaunch(
                        url = url,
                        title = label,
                        episodes = episodes,
                        index = index,
                        client = client,
                        source = target.source,
                        playFlag = playFlag,
                        vodInfo = vodInfo,
                        music = music,
                    ),
                )
            },
        )
        return
    }

    val searchPartition = searchPartitionTarget
    if (searchPartition != null) {
        DesktopSearchPartitionPage(
            videos = searchPartition.videos,
            title = searchPartition.title,
            contentPadding = contentPadding,
            onBack = { searchPartitionTarget = null },
            onCardClick = { video ->
                openVideo(video) { searchController.search(searchController.searchedTitle) }
            },
            onSearchSimilar = { keyword ->
                searchPartitionTarget = null
                searchOpen = true
                searchController.search(keyword)
            },
        )
        return
    }

    if (recommendOpen) {
        DesktopSearchPartitionPage(
            // 与首页推荐行保持同一口径：hero 那几张已经在轮播里，不再重复出现在「全部」页
            videos = controller.recVideos.drop(HOME_HERO_VIDEO_COUNT),
            title = stringResource(Res.string.home_recommend),
            contentPadding = contentPadding,
            onBack = { recommendOpen = false },
            onCardClick = { video ->
                openVideo(video) { controller.refresh() }
            },
            onSearchSimilar = { keyword ->
                recommendOpen = false
                searchOpen = true
                searchController.search(keyword)
            },
        )
        return
    }

    if (searchOpen) {
        DesktopSearchPage(
            controller = searchController,
            contentPadding = contentPadding,
            onBack = { searchOpen = false },
            onCardClick = { video ->
                openVideo(video) { searchController.search(searchController.searchedTitle) }
            },
            onOpenPartition = { videos, name ->
                searchPartitionTarget = SearchPartitionTarget(videos, name)
            },
        )
        return
    }

    val partition = partitionTarget
    if (partition != null) {
        PartitionPage(
            controller = controller,
            sort = partition,
            contentPadding = contentPadding,
            onBack = { partitionTarget = null },
            onCardClick = { video ->
                openVideo(video) { controller.refreshPartition(partition.id.orEmpty()) }
            },
            onSearchSimilar = { keyword ->
                partitionTarget = null
                searchOpen = true
                searchController.search(keyword)
            },
        )
        return
    }

    LaunchedEffect(Unit) { onHomeVisibleChange(true) }
    DisposableEffect(Unit) { onDispose { onHomeVisibleChange(false) } }

    HomeScreen(
        state = HomeScreenState(
            pageLoading = controller.pageLoading,
            sources = controller.sources,
            currentSource = controller.source,
            sourceHealth = sourceHealth,
            recState = controller.recState,
            recVideos = controller.recVideos,
            partitions = controller.homePartitions,
            sorts = controller.homeSorts,
            activeSortId = controller.activeSortId,
            sortLoadFailed = controller.sortLoadFailed,
            continueWatching = controller.continueWatching,
            playedPercents = playedPercents,
            episodeTotals = episodeTotals,
            subscribeItems = controller.subscribeOptions,
            activeSubscribeIndex = controller.activeSubscribeIndex,
            searchSources = controller.searchableSources,
            searchPickedKeys = controller.searchPickedKeys,
            siteManage = controller.siteManage,
        ),
        actions = HomeScreenActions(
            onRefresh = { controller.refresh() },
            onRetrySort = { controller.refresh() },
            onSelectSort = controller::selectSort,
            onApplyFilter = controller::applyFilter,
            onLoadMorePartition = controller::loadMore,
            onRetryPartition = controller::retryPartition,
            // 源抽屉里点「配置 • 中心」：不切换首页源，直接打开原生配置页
            onSwitchSource = { site ->
                if (isConfigCenterSource(site)) {
                    jarConfigSource = site
                } else {
                    controller.selectSource(site)
                }
            },
            onSwitchSubscribe = { controller.switchSubscribe(it) },
            onOpenSources = { controller.probeSourceHealth() },
            onApplySearchSources = controller::applySearchSources,
            onSiteManageReorder = controller::reorderSites,
            onSiteManageToggleHidden = controller::toggleSiteHidden,
            onSiteManageToggleProtected = controller::toggleSiteProtected,
            onUnlockSites = controller::unlockSites,
            onSetSitePassword = controller::setSitePassword,
            onLockSites = controller::lockSites,
            onOpenSearch = { searchOpen = true },
            onSearchSimilar = { keyword ->
                // 「搜索相似」直接进独立搜索页，而不是旧的分区网格
                detailTarget = null
                searchOpen = true
                searchController.search(keyword)
            },
            onOpenConfigManage = { configOpen = true },
            onOpenPartition = { sort ->
                controller.selectSort(sort.id.orEmpty())
                partitionTarget = sort
            },
            onOpenRecommend = { recommendOpen = true },
            onOpenRecords = onOpenRecords,
            onOpenDetail = { id, sourceKey, title, picture -> openDetail(id, sourceKey, title, picture) },
            onOpenContinue = { vod -> openDetail(vod.id, vod.sourceKey, vod.name, vod.pic) },
            onCardClick = { video ->
                openVideo(video) { controller.refresh() }
            },
        ),
        contentPadding = contentPadding,
    )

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

/** 配置中心源（jar 里 `csp_Config`）：分类项全是 Android 弹窗式配置，桌面换自己的实现。 */
private fun isConfigCenterSource(site: SourceBean): Boolean =
    site.api.orEmpty().substringBefore(';').substringBefore('?').trim()
        .equals("csp_Config", ignoreCase = true)

/** action 返回只取 `msg`；其余字段随 jar 版本漂移，宿主不解析。 */
private fun actionMessage(body: String): String? = try {
    JSONObject(body).optString("msg").takeIf { it.isNotEmpty() }
} catch (t: Throwable) {
    null
}

internal data class DetailTarget(
    val source: SourceBean,
    val videoId: String,
    val title: String,
    val pic: String? = null,
)

/** 搜索结果某个来源的「全部」页参数（标题 + 该来源的命中列表）。 */
internal data class SearchPartitionTarget(
    val videos: List<Movie.Video>,
    val title: String,
)

/** 分区全量页：顶部返回 + 网格（筛选/翻页与首页同一套控制器逻辑）。 */
@Composable
private fun PartitionPage(
    controller: DesktopBrowseController,
    sort: MovieSort.SortData,
    contentPadding: PaddingValues,
    onBack: () -> Unit,
    onCardClick: (Movie.Video) -> Unit,
    onSearchSimilar: (String) -> Unit,
) {
    val navStart = contentPadding.calculateStartPadding(LocalLayoutDirection.current)
    val navBottom = contentPadding.calculateBottomPadding()
    val pullState = rememberPullToRefreshState()
    val p = controller.partitions.firstOrNull { it.sort.id == sort.id }
    // 筛选入口的位置与手机端分区页一致：顶栏右侧图标；这里递增数值通知网格层打开 FilterSheet
    var filterRequest by remember { mutableStateOf(0) }
    // 与首页/搜索页一致：卡片长按弹「收藏 / 搜相似」菜单
    val vodMenu = rememberDesktopVodCardMenu()

    AppTopBarScaffold(
        topBarStartInset = navStart,
        titleContent = {
            Text(
                text = sort.name.orEmpty(),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        navigationIcon = {
            TopBarActionBox(
                iconRes = Res.drawable.ic_arrow_left,
                contentDescription = stringResource(Res.string.common_back),
                onClick = onBack,
            )
        },
        actions = {
            if (sort.filters.isNotEmpty()) {
                TopBarActionBox(
                    iconRes = Res.drawable.ic_filter,
                    contentDescription = stringResource(Res.string.common_filter),
                    // 有已选条件时高亮，与手机端分区页一致
                    tint = if (sort.filterSelectCount() > 0) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    onClick = { filterRequest++ },
                )
            }
        },
    ) { topPad, _ ->
        if (p == null) {
            Box(
                modifier = Modifier.fillMaxSize().padding(bottom = navBottom),
                contentAlignment = Alignment.Center,
            ) {
                PlatformLoadingIndicator(Modifier.size(48.dp))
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
                topPadding = topPad,
                contentPadding = PaddingValues(start = navStart, bottom = navBottom),
                pullState = pullState,
                onCardClick = onCardClick,
                onCardLongClick = { vodMenu.show(it) },
                // 分区页不显示「继续观看」行（与原版分区页版式一致），这两个回调不会被触发
                onOpenRecords = {},
                onOpenContinue = {},
                // 顶栏已显示分类名：隐藏重复的分类胶囊，筛选入口移到顶栏（与手机端分区页一致）
                showSortTabs = false,
                // 内容可滚进顶栏区域，顶栏才有内容可采样，毛玻璃不会退化成纯色
                contentUnderTopBar = true,
                filterRequest = filterRequest,
            )
        }
    }
    VodCardMenu(vodMenu, onSearchSimilar)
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

    /** 站点管理面板状态（排序 / 隐藏 / 密码保护），与抽屉共用同一份站点数据。 */
    var siteManage: SiteManageUiState by mutableStateOf(SiteManageUiState())
        private set

    /** 未过滤的站点（含隐藏 / 受保护站点），[sources] 与 [siteManage] 都由它派生。 */
    private var rawSites: List<SourceBean> = emptyList()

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

    /** 分区首屏并发闸门（与手机端 HomeViewModel.loadSemaphore 同值），防止一次打爆源站。 */
    private val partitionSemaphore = Semaphore(2)

    val apiUrl: String get() = repo.apiUrl

    // --- 搜索站点 / 订阅源（首页 ⋯ 与订阅抽屉共用） ---------------------

    val searchableSources: List<SourceBean>
        get() = sources.filter { it.isSearchable() }

    /** 与手机端同一口径：没选过=全选；选空=不搜任何站点。 */
    val searchPickedKeys: Set<String>
        get() {
            val keys = searchableSources.mapNotNull { it.key }.toSet()
            val stored = SearchSettingsState.currentSelection()
            return when {
                stored == null -> keys
                stored.isEmpty() -> emptySet()
                else -> stored.filter { it in keys }.toSet().ifEmpty { keys }
            }
        }

    fun applySearchSources(next: Set<String>) {
        SearchSettingsState.putSourcesForSearch(next, searchableSources.mapNotNull { it.key }.toSet())
    }

    /** 订阅源抽屉：KV `subscribe_list`，与配置管理页同一存盘格式（名字\t地址）。 */
    val subscribeOptions: List<HomeSubscribeOption>
        get() = KV.get(KVKeys.SUBSCRIBE_LIST, ArrayList<String>()).map { raw ->
            val index = raw.indexOf('\t')
            if (index < 0) {
                HomeSubscribeOption(raw, raw)
            } else {
                HomeSubscribeOption(raw.substring(0, index), raw.substring(index + 1))
            }
        }

    val activeSubscribeIndex: Int
        get() = subscribeOptions.indexOfFirst { it.url == repo.apiUrl }

    fun switchSubscribe(option: HomeSubscribeOption) {
        if (option.url.isEmpty() || option.url == repo.apiUrl) return
        switchConfig(option.url)
    }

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
                    rawSites = loaded
                    refreshSiteLists()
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

    /** 配置管理页改动订阅后重载：走磁盘缓存拿新站点，再回到首页首源。 */
    fun reloadConfig() {
        scope.launch {
            pageLoading = true
            error = null
            val result = repo.load(useCache = true)
            result.fold(
                onSuccess = { loaded ->
                    rawSites = loaded
                    refreshSiteLists()
                    source = repo.homeSource()
                    sorts = emptyList()
                    partitions = emptyList()
                    activeSortId = null
                    sortLoadFailed = false
                    loadingKeys.clear()
                    recState = PartitionState.Idle
                    recVideos = emptyList()
                    recSortId = null
                    if (source == null) pageLoading = false else refresh()
                },
                onFailure = {
                    rawSites = emptyList()
                    refreshSiteLists()
                    source = null
                    pageLoading = false
                    error = "配置加载失败：" + it.message
                },
            )
        }
    }

    fun ensureSource() {
        rawSites = repo.sites()
        refreshSiteLists()
        if (source == null) {
            source = repo.homeSource()
            source?.let { refresh() }
        }
    }

    /** 按站点管理规则重算抽屉列表与管理面板状态。 */
    private fun refreshSiteLists() {
        val apiUrl = repo.apiUrl
        sources = SiteManageRules.apply(rawSites, apiUrl)
        siteManage = SiteManageUiState(
            sources = SiteManageRules.ordered(rawSites, apiUrl),
            hidden = SiteManageRules.hidden(apiUrl),
            protectedSites = SiteManageRules.protected(apiUrl),
            hasPassword = SiteManageRules.hasPassword(),
            unlocked = SiteManageRules.isUnlocked(),
        )
    }

    fun reorderSites(keys: List<String>) {
        SiteManageRules.setOrder(repo.apiUrl, keys)
        refreshSiteLists()
    }

    fun toggleSiteHidden(key: String, hidden: Boolean) {
        SiteManageRules.setHidden(repo.apiUrl, key, hidden)
        refreshSiteLists()
        fallbackIfCurrentHidden()
    }

    fun toggleSiteProtected(key: String, protected: Boolean) {
        SiteManageRules.setProtected(repo.apiUrl, key, protected)
        refreshSiteLists()
        fallbackIfCurrentHidden()
    }

    fun unlockSites(password: String): Boolean {
        val ok = SiteManageRules.verifyPassword(password)
        if (ok) refreshSiteLists()
        return ok
    }

    fun setSitePassword(password: String) {
        SiteManageRules.setPassword(password)
        refreshSiteLists()
    }

    fun lockSites() {
        SiteManageRules.lock()
        refreshSiteLists()
        fallbackIfCurrentHidden()
    }

    /** 当前播放的站点被隐藏/保护后，回到可展示的首页源，避免抽屉里选不到它。 */
    private fun fallbackIfCurrentHidden() {
        val current = source ?: return
        if (sources.any { it.key == current.key }) return
        source = repo.homeSource()
        sorts = emptyList()
        partitions = emptyList()
        activeSortId = null
        sortLoadFailed = false
        loadingKeys.clear()
        refresh()
    }

    /** 打开源抽屉时补齐健康采样：只查没有近期数据的站点，低并发执行。 */
    fun probeSourceHealth() {
        DesktopSiteHealth.probe(
            scope = scope,
            sources = sources,
            supports = { client.supports(it) },
            probe = { client.sorts(it) },
        )
    }

    fun selectSource(site: SourceBean) {
        if (source?.key == site.key) return
        source = site
        // 记住这次选择：下次启动首页直接打开这个站点（站点被删/隐藏时 repo 会自动回退）
        repo.rememberSource(site.key)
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
                            .ifEmpty { homeVideoRec(current) }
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
                        // 首页是「分区纵排」：所有分区同时可见，必须一起拉首屏，
                        // 否则只有第一个分类有内容，其余分区只剩标题和「全部 >」。
                        partitions.forEach { loadPartition(it, Partition.FIRST_PAGE, replace = true) }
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

    /** action 之后只重拉该分类（与手机端 actionResult → refresh 一致，不重建整个首页）。 */
    fun refreshPartition(sortId: String) {
        val partition = partitions.firstOrNull { it.sort.id == sortId } ?: return
        retryPartition(partition)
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
                        .ifEmpty { homeVideoRec(current) }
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

    /**
     * `homeContent` 没带推荐位时的补充：问 spider 的 `homeVideoContent()`。
     * 与手机端 `ListLoader.homeRecList` 同口径，非 type=3 源返回空表。
     */
    private suspend fun homeVideoRec(source: SourceBean): List<Movie.Video> {
        val outcome = client.homeVideo(source)
        if (outcome is Outcome.Ok) return outcome.value.orEmpty()
        AppLog.d("desktop", "homeVideo rec failed " + source.key + ": " + (outcome as Outcome.Err).message)
        return emptyList()
    }

    private fun loadPartition(partition: Partition, page: Int, replace: Boolean) {
        val current = source ?: return
        val key = (current.key ?: "") + "#" + partition.sort.id
        // 只有整页替换（首屏/筛选/重试）才切到 Loading 并清空列表；
        // 追加下一页必须保持 Ready + 已有 videos，否则网格会先变骨架、滚动位置被顶回第一页
        if (replace) {
            update(partition) { it.copy(state = PartitionState.Loading, videos = emptyList(), nextPage = page, maxPage = 0) }
        }
        if (!loadingKeys.add(key)) return
        scope.launch {
            try {
                // 与手机端 HomeViewModel 一致：分区首屏最多并发 2 个，避免一次打出十几个请求被源限流
                val outcome = partitionSemaphore.withPermit {
                    client.category(
                        source = current,
                        sortId = partition.sort.id.orEmpty(),
                        page = page,
                        filterSelect = HashMap(partition.sort.filterSelect),
                    )
                }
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
