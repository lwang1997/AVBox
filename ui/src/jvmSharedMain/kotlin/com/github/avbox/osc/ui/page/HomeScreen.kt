@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.github.avbox.osc.ui.page

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.material3.pulltorefresh.pullToRefresh
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.github.avbox.osc.bean.Movie
import com.github.avbox.osc.bean.MovieSort
import com.github.avbox.osc.bean.SiteHealth
import com.github.avbox.osc.bean.SourceBean
import com.github.avbox.osc.bean.TmdbPosterCache
import com.github.avbox.osc.bean.VodInfo
import com.github.avbox.osc.net.SiteSearch
import com.github.avbox.osc.ui.components.AVBoxBottomSheet
import com.github.avbox.osc.ui.components.AVBoxOptionMenuAction
import com.github.avbox.osc.ui.components.AppTopBarScaffold
import com.github.avbox.osc.ui.components.BackToTopEffect
import com.github.avbox.osc.ui.components.HeroSpotlight
import com.github.avbox.osc.ui.components.HomeBackdrop
import com.github.avbox.osc.ui.components.HomeHeroBackdrop
import com.github.avbox.osc.ui.components.LoadState
import com.github.avbox.osc.ui.components.LoadStateBox
import com.github.avbox.osc.ui.components.LocalSheetDismiss
import com.github.avbox.osc.ui.components.SearchField
import com.github.avbox.osc.ui.components.SearchSettingsSheet
import com.github.avbox.osc.ui.components.SettingsCard
import com.github.avbox.osc.ui.components.SettingsCardPosition
import com.github.avbox.osc.ui.components.SettingsGroup
import com.github.avbox.osc.ui.components.SettingsOptionRow
import com.github.avbox.osc.ui.components.SettingsRow
import com.github.avbox.osc.ui.components.SiteHealthBadge
import com.github.avbox.osc.ui.components.SkeletonBox
import com.github.avbox.osc.ui.components.VodCard
import com.github.avbox.osc.ui.components.VodCardMenu
import com.github.avbox.osc.ui.components.VodCardStyle
import com.github.avbox.osc.ui.components.WithTmdbPosterLookup
import com.github.avbox.osc.ui.components.cardAspectRatio
import com.github.avbox.osc.ui.components.clearFocusOnDrag
import com.github.avbox.osc.ui.components.glassTopBarSurface
import com.github.avbox.osc.ui.components.heroSpotlightHeight
import com.github.avbox.osc.ui.components.homeHeroBackdropSupported
import com.github.avbox.osc.ui.components.rememberVodCardMenuState
import com.github.avbox.osc.ui.platform.LocalWindowTopBarInset
import com.github.avbox.osc.ui.platform.PlatformLoadingIndicator
import com.github.avbox.osc.ui.platform.horizontalDragScroll
import com.github.avbox.osc.ui.platform.platformHomeTopBarLogoVisible
import com.github.avbox.osc.ui.platform.PlatformToast
import com.github.avbox.osc.ui.platform.screenHeightDp
import com.github.avbox.osc.ui.theme.AppThemeState
import com.github.avbox.osc.ui.theme.ContinuousCapsule
import com.github.avbox.osc.ui.theme.cardContainer
import com.github.avbox.osc.util.HomeSettings
import com.github.avbox.ui.resources.Res
import com.github.avbox.ui.resources.common_all
import com.github.avbox.ui.resources.common_empty_content
import com.github.avbox.ui.resources.common_load_failed_network
import com.github.avbox.ui.resources.common_retry
import com.github.avbox.ui.resources.common_search
import com.github.avbox.ui.resources.config_add_subscribe
import com.github.avbox.ui.resources.config_empty_subscribe
import com.github.avbox.ui.resources.home_all_categories
import com.github.avbox.ui.resources.home_load_timeout
import com.github.avbox.ui.resources.home_no_source
import com.github.avbox.ui.resources.home_recommend
import com.github.avbox.ui.resources.home_site_search_empty
import com.github.avbox.ui.resources.home_site_search_hint
import com.github.avbox.ui.resources.home_subscription_source
import com.github.avbox.ui.resources.ic_arrow_down
import com.github.avbox.ui.resources.ic_empty_record
import com.github.avbox.ui.resources.ic_launcher_foreground
import com.github.avbox.ui.resources.ic_more_vert
import com.github.avbox.ui.resources.search_settings
import com.github.avbox.ui.resources.settings_config_manage
import com.github.avbox.ui.resources.settings_site_manage
import com.github.avbox.ui.resources.site_manage_subtitle
import com.github.avbox.ui.resources.toast_source_auto_disabled
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

/** 首页推荐位取前 N 个做 hero 轮播（与 HomeViewModel.HERO_VIDEO_COUNT 同值）。 */
const val HOME_HERO_VIDEO_COUNT = 5

private val HomeSourceCapsuleMaxWidth = 240.dp

private const val CapsuleLogoZoom = 1.5f

private val HomeTopBarControlSpacing = 8.dp

/** 订阅源选项（app 侧 SubscribeSource 的共享投影）。 */
data class HomeSubscribeOption(val name: String, val url: String)

/**
 * 首页纯展示状态（T5 契约）：app 的 HomeViewModel 与桌面 DesktopBrowseController
 * 各自收集数据后组装；本类不含任何平台依赖。
 */
data class HomeScreenState(
    val pageLoading: Boolean = false,
    val sources: List<SourceBean> = emptyList(),
    val currentSource: SourceBean? = null,
    val sourceHealth: Map<String, SiteHealth> = emptyMap(),
    val subscribeItems: List<HomeSubscribeOption> = emptyList(),
    val activeSubscribeIndex: Int = -1,
    val recState: PartitionState = PartitionState.Idle,
    val recVideos: List<Movie.Video> = emptyList(),
    /** 与 [recVideos] 下标对齐的 hero 轮播 TMDB 海报 path，空串表示未命中。 */
    val heroTmdbPaths: List<String> = emptyList(),
    val partitions: List<Partition> = emptyList(),
    val sorts: List<MovieSort.SortData> = emptyList(),
    val activeSortId: String? = null,
    val continueWatching: List<VodInfo> = emptyList(),
    val playedPercents: Map<String, Int> = emptyMap(),
    val episodeTotals: Map<String, Int> = emptyMap(),
    val sortLoadFailed: Boolean = false,
    val tmdbCache: TmdbPosterCache? = null,
    val searchSources: List<SourceBean> = emptyList(),
    val searchPickedKeys: Set<String> = emptySet(),
    /** 站点管理面板状态（排序 / 隐藏 / 密码保护）。 */
    val siteManage: SiteManageUiState = SiteManageUiState(),
)

/** 首页动作回调（页面跳转等平台差异全部留在宿主侧）。 */
class HomeScreenActions(
    val onRefresh: () -> Unit = {},
    val onRetrySort: () -> Unit = {},
    val onSelectSort: (String) -> Unit = {},
    val onApplyFilter: (Partition, Map<String, String>) -> Unit = { _, _ -> },
    val onLoadMorePartition: (Partition) -> Unit = {},
    val onRetryPartition: (Partition) -> Unit = {},
    val onSwitchSource: (SourceBean) -> Unit = {},
    val onSwitchSubscribe: (HomeSubscribeOption) -> Unit = {},
    val isSubscribeDisabled: (HomeSubscribeOption) -> Boolean = { false },
    val onRefreshSubscribes: () -> Unit = {},
    val onOpenSearch: () -> Unit = {},
    /** 源抽屉打开（桌面端用它触发站点健康补查，手机端忽略）。 */
    val onOpenSources: () -> Unit = {},
    val onSearchSimilar: (String) -> Unit = {},
    val onApplySearchSources: (Set<String>) -> Unit = {},
    /** 站点管理：保存顺序 / 隐藏 / 密码保护。 */
    val onSiteManageReorder: (List<String>) -> Unit = {},
    val onSiteManageToggleHidden: (String, Boolean) -> Unit = { _, _ -> },
    val onSiteManageToggleProtected: (String, Boolean) -> Unit = { _, _ -> },
    /** 抽屉输入框里的密码校验：通过返回 true（宿主同时刷新站点列表）。 */
    val onUnlockSites: (String) -> Boolean = { false },
    val onSetSitePassword: (String) -> Unit = {},
    val onLockSites: () -> Unit = {},
    val onOpenConfigManage: () -> Unit = {},
    val onOpenPartition: (MovieSort.SortData) -> Unit = {},
    val onOpenDetail: (id: String?, sourceKey: String?, title: String?, picture: String?) -> Unit = { _, _, _, _ -> },
    val onOpenContinue: (VodInfo) -> Unit = {},
    val onCardClick: (Movie.Video) -> Unit = {},
    val isVideoCollected: suspend (Movie.Video) -> Boolean = { false },
    val onCollectToggle: (Movie.Video, Boolean) -> Unit = { _, _ -> },
    val onOpenRecords: () -> Unit = {},
)

/**
 * 首页（自 app HomePage.kt 下沉，T5 范式）。
 *
 * 版式两分支与手机端逐行一致：
 * - Horizontal：hero 轮播 + 继续观看 + 分类胶囊 + 推荐/分区横滑
 * - Vertical：HomeGridLayout（分类筛选 + 网格）
 */
@Composable
fun HomeScreen(
    state: HomeScreenState,
    actions: HomeScreenActions,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    /** 强制首页版式：桌面端固定普通网格，与原版 1.4.0 一致。 */
    layoutOverride: HomeSettings.HomeLayout? = null,
) {
    val navStart = contentPadding.calculateStartPadding(LocalLayoutDirection.current)
    val navBottom = contentPadding.calculateBottomPadding()
    // 桌面端沉浸标题栏：内容（含 hero 背幕）铺到窗口顶端，顶栏单独让开自绘标题栏那一条
    val windowTopInset = LocalWindowTopBarInset.current
    val screenHeight = screenHeightDp()
    val currentSource = state.currentSource
    val sources = state.sources
    val vodMenu = rememberVodCardMenuState(
        lookupCollected = { video: Movie.Video -> actions.isVideoCollected(video) },
        onCollectToggle = actions.onCollectToggle,
    )

    val listState = rememberLazyListState()
    // 推荐流是首页的外层列表；竖排版式下由 HomeGridLayout 覆盖成当前分区的网格
    BackToTopEffect(listState)
    val pullState = rememberPullToRefreshState()

    val storedHomeLayout by HomeSettings.layoutFlow.collectAsStateWithLifecycle()
    val homeLayout = layoutOverride ?: storedHomeLayout
    val heroBackdropEnabled = homeLayout == HomeSettings.HomeLayout.Horizontal &&
        homeHeroBackdropSupported
    val darkTheme = AppThemeState.isDark(isSystemInDarkTheme())
    val disabledNotice = stringResource(Res.string.toast_source_auto_disabled)
    var backdropSeed by remember { mutableStateOf<Int?>(null) }
    var backdropPic by remember { mutableStateOf("") }
    var showSourceSheet by remember { mutableStateOf(false) }
    var showSiteManage by remember { mutableStateOf(false) }
    // 抽屉退场动画结束后再打开管理面板：SheetHost 只有一个槽位，同时提交会互相顶掉
    var pendingSiteManage by remember { mutableStateOf(false) }
    var showSearchSettings by remember { mutableStateOf(false) }
    var sourceQuery by remember { mutableStateOf("") }
    LaunchedEffect(showSourceSheet, pendingSiteManage) {
        if (!showSourceSheet && pendingSiteManage) {
            pendingSiteManage = false
            showSiteManage = true
        }
    }
    val backdropContainer by animateColorAsState(
        targetValue = backdropSeed
            ?.takeIf { homeLayout == HomeSettings.HomeLayout.Horizontal }
            ?.let { Color(HomeBackdrop.surfaceOf(it, darkTheme)) }
            ?: MaterialTheme.colorScheme.surfaceContainer,
        animationSpec = tween(200),
        label = "homeBackdrop",
    )

    AppTopBarScaffold(
        collapseEnabled = false,
        topBarStartInset = navStart,
        topBarTopInset = windowTopInset,
        topScrimEnabled = homeLayout != HomeSettings.HomeLayout.Horizontal,
        containerColor = backdropContainer,
        titleContent = {
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .widthIn(
                            max = minOf(
                                HomeSourceCapsuleMaxWidth,
                                maxWidth - HomeTopBarControlSpacing,
                            ),
                        )
                        .glassTopBarSurface(ContinuousCapsule, MaterialTheme.colorScheme.cardContainer)
                        .heightIn(min = 40.dp)
                        .clickable {
                            actions.onRefreshSubscribes()
                            actions.onOpenSources()
                            showSourceSheet = true
                        }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (platformHomeTopBarLogoVisible()) {
                        val capsuleLogo = painterResource(Res.drawable.ic_launcher_foreground)
                        Box(
                            modifier = Modifier
                                .size(26.dp)
                                .drawBehind {
                                    scale(CapsuleLogoZoom, androidx.compose.ui.geometry.Offset(size.width / 2, size.height / 2)) {
                                        with(capsuleLogo) { draw(size) }
                                    }
                                },
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                    }
                    Text(
                        text = currentSource?.name?.takeIf { it.isNotEmpty() }
                            ?: stringResource(Res.string.home_subscription_source),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Spacer(modifier = Modifier.width(2.dp))
                    Icon(
                        painter = painterResource(Res.drawable.ic_arrow_down),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        },
        actions = {
            Row(
                modifier = Modifier
                    .height(40.dp)
                    .glassTopBarSurface(ContinuousCapsule, MaterialTheme.colorScheme.surfaceBright),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (state.searchSources.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clickable { showSearchSettings = true },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painter = painterResource(Res.drawable.ic_more_vert),
                            contentDescription = stringResource(Res.string.search_settings),
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clickable { actions.onOpenSearch() },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Filled.Search,
                        contentDescription = stringResource(Res.string.common_search),
                        tint = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        },
    ) { topPad, _ ->
        if (heroBackdropEnabled && backdropPic.isNotEmpty()) {
            HomeHeroBackdrop(pic = backdropPic, scrimColor = backdropContainer)
        }
        when {
            state.pageLoading -> {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center,
                ) {
                    PlatformLoadingIndicator(Modifier.size(64.dp))
                }
            }
            sources.isEmpty() -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = topPad, bottom = navBottom),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            painter = painterResource(Res.drawable.ic_empty_record),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(64.dp),
                        )
                        Spacer(Modifier.size(12.dp))
                        Text(
                            text = stringResource(Res.string.home_no_source),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        TextButton(onClick = actions.onOpenConfigManage) {
                            Text(stringResource(Res.string.config_add_subscribe))
                        }
                    }
                }
            }
            else -> {
                if (homeLayout == HomeSettings.HomeLayout.Vertical) {
                    WithTmdbPosterLookup(state.tmdbCache) {
                        HomeGridLayout(
                            state = HomeGridState(
                                continueWatching = state.continueWatching,
                                playedPercents = state.playedPercents,
                                episodeTotals = state.episodeTotals,
                                sorts = state.sorts,
                                partitions = state.partitions,
                                sourceKey = state.currentSource,
                                sortLoadFailed = state.sortLoadFailed,
                                activeSortId = state.activeSortId,
                            ),
                            actions = HomeGridActions(
                                onSelectSort = actions.onSelectSort,
                                onRefresh = actions.onRefresh,
                                onApplyFilter = actions.onApplyFilter,
                                onRetrySort = actions.onRetrySort,
                                onRetryPartition = actions.onRetryPartition,
                                onLoadMore = actions.onLoadMorePartition,
                            ),
                            topPadding = topPad,
                            contentPadding = contentPadding,
                            pullState = pullState,
                            onCardClick = actions.onCardClick,
                            onCardLongClick = { vodMenu.show(it) },
                            onOpenRecords = actions.onOpenRecords,
                            onOpenContinue = actions.onOpenContinue,
                        )
                    }
                } else LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .pullToRefresh(
                            isRefreshing = false,
                            state = pullState,
                            onRefresh = actions.onRefresh,
                        ),
                    contentPadding = PaddingValues(
                        start = 0.dp,
                        top = 0.dp,
                        bottom = 88.dp + navBottom,
                    ),
                ) {
                    item(key = "hero") {
                        when {
                            state.recState == PartitionState.Ready && state.recVideos.isNotEmpty() -> {
                                WithTmdbPosterLookup(state.tmdbCache) {
                                    HeroSpotlight(
                                        videos = state.recVideos.take(HOME_HERO_VIDEO_COUNT),
                                        backdropColor = backdropContainer,
                                        onBackdropSeed = { argb -> backdropSeed = argb },
                                        onPosterPic = { pic -> backdropPic = pic },
                                        onCardClick = actions.onCardClick,
                                        fadeToBackdrop = heroBackdropEnabled,
                                        tmdbPaths = state.heroTmdbPaths,
                                    )
                                }
                            }
                            state.recState == PartitionState.Loading -> {
                                SkeletonBox(
                                    modifier = Modifier
                                        .fillParentMaxWidth()
                                        .height(heroSpotlightHeight(screenHeight)),
                                )
                            }
                            state.recState == PartitionState.Error -> {
                                Box(
                                    modifier = Modifier
                                        .fillParentMaxWidth()
                                        .height(heroSpotlightHeight(screenHeight))
                                        .background(MaterialTheme.colorScheme.surfaceContainer),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    LoadStateBox(
                                        state = LoadState.Error(),
                                        emptyText = "",
                                        errorText = stringResource(Res.string.home_load_timeout),
                                        retryText = stringResource(Res.string.common_retry),
                                        onRetry = actions.onRefresh,
                                    )
                                }
                            }
                            else -> {
                                Spacer(modifier = Modifier.height(topPad + 8.dp))
                            }
                        }
                    }
                    if (state.continueWatching.isNotEmpty()) {
                        item(key = "continue") {
                            HomeContinueRow(
                                items = state.continueWatching,
                                playedPercents = state.playedPercents,
                                episodeTotals = state.episodeTotals,
                                modifier = Modifier.padding(start = navStart),
                                onOpenAll = actions.onOpenRecords,
                                onOpenItem = actions.onOpenContinue,
                            )
                        }
                    }
                    item(key = "cats") {
                        HomeCategoryChips(
                            sorts = state.sorts,
                            onOpenSort = actions.onOpenPartition,
                            topPadding = if (state.continueWatching.isNotEmpty()) 12.dp else 24.dp,
                            modifier = Modifier.padding(start = navStart),
                        )
                    }
                    if (state.recState != PartitionState.Empty &&
                        (state.recState == PartitionState.Loading ||
                            state.recVideos.size > HOME_HERO_VIDEO_COUNT)
                    ) {
                        item(key = "rec") {
                            WithTmdbPosterLookup(state.tmdbCache) {
                                PartitionSection(
                                    title = stringResource(Res.string.home_recommend),
                                    partitionState = state.recState,
                                    videos = state.recVideos.drop(HOME_HERO_VIDEO_COUNT),
                                    onLoadMore = {},
                                    onCardClick = actions.onCardClick,
                                    onCardLongClick = { vodMenu.show(it) },
                                    modifier = Modifier.padding(start = navStart),
                                )
                            }
                        }
                    }
                    if (state.sortLoadFailed) {
                        item(key = "sort_error") {
                            Row(
                                modifier = Modifier
                                    .fillParentMaxWidth()
                                    .padding(start = navStart)
                                    .padding(horizontal = 16.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = stringResource(Res.string.common_load_failed_network),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(onClick = actions.onRetrySort) {
                                    Text(text = stringResource(Res.string.common_retry))
                                }
                            }
                        }
                    }
                    items(state.partitions, key = { it.sort.id.orEmpty() }) { p ->
                        WithTmdbPosterLookup(state.tmdbCache) {
                            PartitionSection(
                                title = p.sort.name ?: "",
                                partitionState = p.state,
                                videos = p.videos,
                                onLoadMore = { actions.onLoadMorePartition(p) },
                                onCardClick = actions.onCardClick,
                                onCardLongClick = { vodMenu.show(it) },
                                onOpenAll = { actions.onOpenPartition(p.sort) },
                                onRetry = { actions.onRetryPartition(p) },
                                modifier = Modifier.padding(start = navStart),
                            )
                        }
                    }
                }
            }
        }

        if (sources.isNotEmpty() && homeLayout == HomeSettings.HomeLayout.Horizontal) {
            HomePullRefreshIndicator(
                state = pullState,
                isRefreshing = false,
                topPadding = topPad,
                modifier = Modifier.align(Alignment.TopCenter),
            )
        }

        // 桌面端沉浸标题栏：窗口按钮直接压在 hero 画面上，垫一条淡渐变保证按钮始终可辨
        if (windowTopInset > 0.dp) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .height(windowTopInset)
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Black.copy(alpha = 0.22f), Color.Transparent),
                        ),
                    ),
            )
        }
    }

    if (showSourceSheet) {
        AVBoxBottomSheet(
            onDismissRequest = { showSourceSheet = false },
            modifier = Modifier.heightIn(max = (screenHeight * 0.9f).dp),
            title = stringResource(Res.string.home_subscription_source),
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            isScrollable = false,
        ) {
            val dismissAnimated = LocalSheetDismiss.current
            val keyboard = LocalSoftwareKeyboardController.current
            val focusManager = LocalFocusManager.current
            val stateSources = state.sources
            val query0 = sourceQuery
            val filtered = remember(stateSources, query0) { SiteSearch.filter(stateSources, query0) }
            val subscribeOptions = remember(state.subscribeItems) {
                state.subscribeItems.map { it.name.ifEmpty { it.url } }
            }
            val listState = rememberLazyListState()
            val selectedIndex = filtered.indexOfFirst { it.key == currentSource?.key }
            LaunchedEffect(query0.isEmpty()) {
                if (query0.isEmpty() && selectedIndex > 0) listState.scrollToItem(selectedIndex)
            }
            fun switchSubscribe(item: HomeSubscribeOption) {
                if (actions.isSubscribeDisabled(item)) {
                    PlatformToast.show(disabledNotice)
                } else {
                    dismissAnimated()
                    actions.onSwitchSubscribe(item)
                }
            }
            SearchField(
                query = sourceQuery,
                onQueryChange = { sourceQuery = it },
                // 先当站点管理密码校验：命中即解锁并清空输入，不当作搜索词。
                onSearch = {
                    val input = sourceQuery.trim()
                    if (input.isNotEmpty() && actions.onUnlockSites(input)) {
                        sourceQuery = ""
                    }
                    keyboard?.hide()
                },
                hint = stringResource(Res.string.home_site_search_hint),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                trailing = if (subscribeOptions.isEmpty()) {
                    null
                } else {
                    {
                        AVBoxOptionMenuAction(
                            options = subscribeOptions,
                            selectedIndex = state.activeSubscribeIndex,
                            onSelect = { index ->
                                state.subscribeItems.getOrNull(index)?.let(::switchSubscribe)
                            },
                            contentDescription = stringResource(Res.string.home_subscription_source),
                        )
                    }
                },
            )
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .clearFocusOnDrag(focusManager)
                    .pointerInput(focusManager) {
                        detectTapGestures(onTap = { focusManager.clearFocus() })
                    },
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
            ) {
                if (filtered.isEmpty()) {
                    item {
                        LoadStateBox(
                            state = LoadState.Empty,
                            emptyText = stringResource(
                                if (sourceQuery.isEmpty()) Res.string.config_empty_subscribe
                                else Res.string.home_site_search_empty,
                            ),
                            errorText = "",
                            retryText = "",
                            emptyIconRes = Res.drawable.ic_empty_record,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(160.dp),
                        )
                    }
                }
                itemsIndexed(filtered) { index, bean ->
                    val selected = bean.key == currentSource?.key
                    SettingsCard(
                        position = when {
                            filtered.size == 1 -> SettingsCardPosition.SINGLE
                            index == 0 -> SettingsCardPosition.FIRST
                            index == filtered.size - 1 -> SettingsCardPosition.LAST
                            else -> SettingsCardPosition.MIDDLE
                        },
                        modifier = Modifier.padding(bottom = if (index == filtered.lastIndex) 0.dp else 2.dp),
                        color = MaterialTheme.colorScheme.surfaceBright,
                    ) {
                        SettingsOptionRow(
                            title = bean.name ?: bean.key.orEmpty(),
                            selected = selected,
                            onClick = {
                                if (!selected) {
                                    actions.onSwitchSource(bean)
                                }
                                dismissAnimated()
                            },
                            trailing = {
                                SiteHealthBadge(
                                    health = state.sourceHealth[bean.key],
                                    modifier = Modifier.padding(end = 8.dp),
                                )
                            },
                        )
                    }
                }
                item {
                    SettingsGroup(title = null, modifier = Modifier.padding(top = 20.dp)) {
                        // 只有宿主提供了站点管理数据时才显示（配置中心的 HomeScreen 复用不带这些能力）
                        val manageAvailable = state.siteManage.sources.isNotEmpty()
                        SettingsCard(
                            position = if (manageAvailable) SettingsCardPosition.FIRST else SettingsCardPosition.SINGLE,
                            color = MaterialTheme.colorScheme.surfaceBright,
                        ) {
                            SettingsRow(
                                title = stringResource(Res.string.settings_site_manage),
                                subtitle = stringResource(Res.string.site_manage_subtitle),
                                onClick = {
                                    pendingSiteManage = true
                                    dismissAnimated()
                                },
                            )
                        }
                        SettingsCard(
                            position = if (manageAvailable) SettingsCardPosition.LAST else SettingsCardPosition.SINGLE,
                            color = MaterialTheme.colorScheme.surfaceBright,
                        ) {
                            SettingsRow(
                                title = stringResource(Res.string.settings_config_manage),
                                onClick = {
                                    dismissAnimated()
                                    actions.onOpenConfigManage()
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    if (showSiteManage) {
        SiteManageSheet(
            state = state.siteManage,
            onReorder = actions.onSiteManageReorder,
            onToggleHidden = actions.onSiteManageToggleHidden,
            onToggleProtected = actions.onSiteManageToggleProtected,
            onSetPassword = actions.onSetSitePassword,
            onUnlock = actions.onUnlockSites,
            onLock = actions.onLockSites,
            onDismissRequest = { showSiteManage = false },
        )
    }

    if (showSearchSettings) {
        SearchSettingsSheet(
            sources = state.searchSources,
            selected = state.searchPickedKeys,
            onApplySelection = actions.onApplySearchSources,
            onDismiss = { showSearchSettings = false },
        )
    }

    VodCardMenu(vodMenu) { actions.onSearchSimilar(it) }
}

@Composable
private fun PartitionSection(
    title: String,
    partitionState: PartitionState,
    videos: List<Movie.Video>,
    onLoadMore: () -> Unit,
    onCardClick: (Movie.Video) -> Unit,
    onCardLongClick: (Movie.Video) -> Unit,
    onOpenAll: (() -> Unit)? = null,
    onRetry: (() -> Unit)? = null,
    cardWidth: Dp = 110.dp,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.padding(vertical = 8.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f),
            )
            if (onOpenAll != null) {
                HomeCapsule(
                    text = stringResource(Res.string.common_all),
                    onClick = onOpenAll,
                    trailingArrow = true,
                )
            }
        }
        when (partitionState) {
            PartitionState.Idle -> Unit

            PartitionState.Loading -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    repeat(3) {
                        SkeletonBox(
                            modifier = Modifier
                                .weight(1f)
                                .aspectRatio(2f / 3f)
                                .clip(RoundedCornerShape(16.dp)),
                            shape = RoundedCornerShape(16.dp),
                        )
                    }
                }
            }

            PartitionState.Empty -> Text(
                text = stringResource(Res.string.common_empty_content),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp),
            )

            PartitionState.Error -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(Res.string.common_load_failed_network),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { onRetry?.invoke() }) {
                        Text(text = stringResource(Res.string.common_retry))
                    }
                }
            }

            PartitionState.Ready -> {
                val rowState = rememberLazyListState()
                LazyRow(
                    state = rowState,
                    modifier = Modifier.horizontalDragScroll(rowState),
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    itemsIndexed(videos) { _, video ->
                        VodCard(
                            video = video,
                            onClick = { onCardClick(video) },
                            onLongClick = { onCardLongClick(video) },
                            modifier = Modifier.width(cardWidth),
                            style = VodCardStyle.Stacked,
                            aspectRatio = videos.firstOrNull()?.style.cardAspectRatio() ?: (2f / 3f),
                        )
                    }
                    item(key = "more_$title") {
                        LaunchedEffect(videos.size) { onLoadMore() }
                    }
                }
            }
        }
    }
}

@Composable
private fun HomeCategoryChips(
    sorts: List<MovieSort.SortData>,
    onOpenSort: (MovieSort.SortData) -> Unit,
    topPadding: Dp = 24.dp,
    modifier: Modifier = Modifier,
) {
    if (sorts.isEmpty()) return
    Column(modifier = modifier.padding(top = topPadding, bottom = 12.dp)) {
        Text(
            text = stringResource(Res.string.home_all_categories),
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
        )
        val chipState = rememberLazyListState()
        LazyRow(
            state = chipState,
            modifier = Modifier.horizontalDragScroll(chipState),
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(sorts) { sort ->
                HomeCapsule(
                    text = sort.name ?: "",
                    onClick = { onOpenSort(sort) },
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                )
            }
        }
    }
}
