package com.github.avbox.osc.ui.page

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ShortNavigationBar
import androidx.compose.material3.ShortNavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.github.avbox.osc.ui.platform.GlassBackdrop
import com.github.avbox.osc.ui.platform.PlatformPageLifecycleOwner
import com.github.avbox.osc.ui.components.BackToTopFabOverlay
import com.github.avbox.osc.ui.components.BackToTopHost
import com.github.avbox.osc.ui.components.LocalBackToTopHost
import com.github.avbox.osc.ui.components.LocalBackToTopPage
import com.github.avbox.osc.ui.components.LocalSheetHost
import com.github.avbox.osc.ui.components.LocalTopBarGlassPauseRecording
import com.github.avbox.osc.ui.components.SheetHost
import com.github.avbox.osc.ui.components.SheetHostState
import com.github.avbox.osc.ui.currentWindowWidthClass
import com.github.avbox.osc.ui.navbar.FloatingNavBar
import com.github.avbox.osc.ui.navbar.GlassTabItem
import com.github.avbox.osc.ui.navbar.NavAxis
import com.github.avbox.osc.ui.navbar.NavMetrics
import com.github.avbox.osc.ui.platform.isPlatformGlassSupported
import com.github.avbox.osc.ui.platform.platformGlassContentOverlapsNavbar
import com.github.avbox.osc.ui.platform.platformLayerBackdrop
import com.github.avbox.osc.ui.platform.rememberPlatformLayerBackdrop
import com.github.avbox.osc.ui.settings.UiSettingsState
import com.github.avbox.osc.ui.theme.LiquidGlassState
import com.github.avbox.osc.util.HomeSettings
import com.github.avbox.ui.resources.Res
import com.github.avbox.ui.resources.ic_live_fab
import com.github.avbox.ui.resources.common_live
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/**
 * 主壳 tab 描述：label / icon 用跨平台资源，两端共用同一份导航视觉。
 *
 * 页面内容通过 [MainShell] 的 page 插槽注入——Android 侧喂 HomePage/RecordsPage 等
 * ViewModel 驱动的页面，桌面侧喂 DesktopBrowsePage 等轻控制器页面，壳本身零平台依赖。
 */
data class MainShellTab(
    val labelRes: StringResource,
    val icon: DrawableResource,
)

/** 横排玻璃导航时背景带的录制高度：要把悬浮按钮（含底栏、安全区和外边距）一起盖住。 */
private val BackToTopBandExtent = 204.dp

/** 侧边 rail 时按钮自己录制的右下角方块边长：按钮 + 外边距 + 模糊/折射的采样余量。 */
private val BackToTopCornerSide = 216.dp

/**
 * 主界面导航壳（自 app MainScreen.kt 的 MainContent 下沉，T5 范式）。
 *
 * 平台差异处理：
 * - 「液态玻璃导航」的 SDK 门槛改走 [isPlatformGlassSupported] 接缝（桌面端恒可用）
 * - 返回键退出 / Boot 弹窗 / 更新弹窗 / 直播跳转等留在平台侧壳（app 的 MainScreen.kt）
 * - 页面生命周期门控（后台 tab 降为 STARTED）在共享层用 lifecycle-compose 完成，
 *   两端同一份实现（lifecycle-runtime-compose 是 KMP 构件）
 */
@Composable
fun MainShell(
    tabs: List<MainShellTab>,
    page: @Composable (index: Int, contentPadding: PaddingValues, selectTab: (Int) -> Unit) -> Unit,
    onLiveAction: (() -> Unit)? = null,
    /** 强制导航形态（桌面宽窗口固定底部悬浮胶囊，与手机版设计一致，内容能滚到导航后面被模糊）。 */
    navAxisOverride: NavAxis? = null,
    /**
     * 隐藏全部导航（底部胶囊 / 玻璃带 / 侧边 rail）。
     *
     * 桌面端播放页就在页面插槽里，导航浮层会压住播放控制条，播放期间必须收起。
     */
    navHidden: Boolean = false,
    /** 当前所在 tab 变化（桌面端据此判断首页是否要沉浸到自绘标题栏下面；手机端不传）。 */
    onPageChanged: ((Int) -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    val pagerState = rememberPagerState(pageCount = { tabs.size })

    LaunchedEffect(pagerState) {
        val listener = onPageChanged ?: return@LaunchedEffect
        snapshotFlow { pagerState.currentPage }.collect { listener(it) }
    }

    LaunchedEffect(pagerState) {
        withFrameNanos { }
        withFrameNanos { }
        pagerState.scrollBy(1f)
        pagerState.scrollBy(-1f)
    }

    val sheetHost = remember { SheetHostState() }
    val navConfig = UiSettingsState.config
    val navAnimationEnabled = !navConfig.navAnimationDisabled
    val navLiveHidden = navConfig.navLiveHidden || onLiveAction == null

    val selectTab: (Int) -> Unit = { index ->
        scope.launch {
            if (navAnimationEnabled) {
                pagerState.animateScrollToPage(index)
            } else {
                pagerState.scrollToPage(index)
            }
        }
    }
    val liquidGlassConfig = LiquidGlassState.config
    val liquidGlassEnabled = liquidGlassConfig.navbarEnabled && isPlatformGlassSupported()
    val liquidBackdropBgColor = MaterialTheme.colorScheme.surfaceContainer
    val liquidBackdropOnDraw: ContentDrawScope.() -> Unit =
        remember(liquidBackdropBgColor) {
            { drawRect(liquidBackdropBgColor); drawContent() }
        }
    val liquidBackdrop = rememberPlatformLayerBackdrop(onDraw = liquidBackdropOnDraw)
    val pauseGlassRecording: () -> Boolean = remember(pagerState, sheetHost) {
        { pagerState.isScrollInProgress || sheetHost.request != null }
    }
    val pauseTopBarRecording: () -> Boolean = remember(pagerState) {
        { pagerState.isScrollInProgress }
    }
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current

    val navAxis = navAxisOverride ?: NavMetrics.axisFor(currentWindowWidthClass())
    val railMode = navAxis == NavAxis.Vertical
    val surfaceNavVisible = !liquidGlassEnabled && !navHidden
    val navBarsPadding = WindowInsets.navigationBars.asPaddingValues()
    val navBandExtent = NavMetrics.BAND_EXTENT_DP.dp

    // 回到顶部按钮的玻璃底：
    // - 横排玻璃导航：直接复用底栏那条每帧都在录的背景带（录制高度抬到按钮之上），
    //   不再给按钮多录一层 —— 否则滚动时每帧要多跑一遍整页绘制。
    // - 侧边 rail / 无玻璃导航：底栏在左侧或没有，单独录右下角一小块。
    val backToTopHost = remember { BackToTopHost() }
    val glassControlsEnabled = liquidGlassConfig.controlsEnabled && isPlatformGlassSupported()
    val backToTopSharesNavBand = liquidGlassEnabled && navAxis == NavAxis.Horizontal
    val backToTopOwnBackdrop = if (backToTopSharesNavBand) null else rememberPlatformLayerBackdrop()
    val backToTopBackdrop: GlassBackdrop? =
        if (backToTopSharesNavBand) liquidBackdrop else backToTopOwnBackdrop
    val backToTopCornerPx = with(density) { BackToTopCornerSide.toPx() }
    val backToTopCornerBounds: (Size) -> Rect? = remember(backToTopCornerPx) {
        { size ->
            val side = backToTopCornerPx
            Rect(
                left = (size.width - side).coerceAtLeast(0f),
                top = (size.height - side).coerceAtLeast(0f),
                right = size.width,
                bottom = size.height,
            )
        }
    }
    val pauseBackToTopRecording: () -> Boolean = remember(
        backToTopHost,
        pagerState,
        sheetHost,
        glassControlsEnabled,
        navHidden,
    ) {
        {
            !glassControlsEnabled ||
                navHidden ||
                pagerState.isScrollInProgress ||
                sheetHost.request != null ||
                backToTopHost.targetOf(pagerState.targetPage)?.shouldShow?.value != true
        }
    }
    val recordedBandExtent = if (backToTopSharesNavBand) {
        maxOf(navBandExtent, BackToTopBandExtent)
    } else {
        navBandExtent
    }
    val liquidBackdropBounds: (Size) -> Rect? = remember(density, recordedBandExtent, navAxis) {
        { size ->
            val extentPx = with(density) { recordedBandExtent.toPx() }
            if (navAxis == NavAxis.Horizontal) {
                Rect(0f, size.height - extentPx, size.width, size.height)
            } else {
                Rect(0f, 0f, extentPx, size.height)
            }
        }
    }
    val navReserve = NavMetrics.reserveDp(liquidGlassEnabled, navAxis).dp
    // 悬浮按钮要压在底部导航之上：玻璃导航是「留白 + 胶囊」，实体导航还要多让一个底栏高度
    val backToTopBottomGap = when {
        railMode -> 16.dp
        liquidGlassEnabled -> (NavMetrics.MARGIN_DP + NavMetrics.BAR_CROSS_DP + 12).dp
        else -> 92.dp
    }
    val pageContentPadding: PaddingValues = when {
        // 与原版桌面一致：二级路由（详情/分区/设置子页）与播放页不渲染导航，也不保留导航占位
        navHidden -> PaddingValues(0.dp)

        railMode -> PaddingValues(
            start = navReserve + navBarsPadding.calculateStartPadding(layoutDirection),
            bottom = navBarsPadding.calculateBottomPadding(),
        )

        // 玻璃导航：桌面端内容延伸到导航条后面（背幕才有东西可模糊）；手机端保持避让
        liquidGlassEnabled && platformGlassContentOverlapsNavbar() -> PaddingValues(0.dp)

        liquidGlassEnabled -> PaddingValues(
            bottom = navBarsPadding.calculateBottomPadding() + navReserve,
        )

        else -> PaddingValues(0.dp)
    }
    val tabLabels = tabs.map { stringResource(it.labelRes) }
    val glassTabs = remember(tabLabels) {
        tabs.mapIndexed { index, tab -> GlassTabItem(tab.icon, tabLabels[index]) }
    }
    val liveActionLabel = stringResource(Res.string.common_live)
    val liveActionItem = remember(liveActionLabel) { GlassTabItem(Res.drawable.ic_live_fab, liveActionLabel) }
    val openLive: () -> Unit = onLiveAction ?: {}
    CompositionLocalProvider(
        LocalSheetHost provides sheetHost,
        LocalTopBarGlassPauseRecording provides pauseTopBarRecording,
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Scaffold(
                containerColor = MaterialTheme.colorScheme.surfaceContainer,
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                bottomBar = {
                    if (surfaceNavVisible && !railMode) {
                        ShortNavigationBar(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        ) {
                            tabs.forEachIndexed { index, tab ->
                                if (!navLiveHidden && index == NavMetrics.actionSlotFor(tabs.size)) {
                                    ShortNavigationBarItem(
                                        selected = false,
                                        onClick = openLive,
                                        icon = {
                                            Icon(
                                                painterResource(liveActionItem.iconRes),
                                                contentDescription = null,
                                            )
                                        },
                                        label = null,
                                    )
                                }
                                val selected = pagerState.targetPage == index
                                ShortNavigationBarItem(
                                    selected = selected,
                                    onClick = { selectTab(index) },
                                    icon = {
                                        Icon(
                                            painterResource(tab.icon),
                                            contentDescription = stringResource(tab.labelRes),
                                        )
                                    },
                                    label = if (selected) {
                                        { Text(stringResource(tab.labelRes)) }
                                    } else {
                                        null
                                    },
                                )
                            }
                        }
                    }
                },
            ) { innerPadding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(
                            if (liquidGlassEnabled) {
                                Modifier.platformLayerBackdrop(liquidBackdrop, liquidBackdropBounds, pauseGlassRecording)
                            } else {
                                Modifier
                            }
                        )
                        .then(
                            if (!backToTopSharesNavBand && !navHidden && glassControlsEnabled) {
                                Modifier.platformLayerBackdrop(
                                    backToTopOwnBackdrop ?: liquidBackdrop,
                                    backToTopCornerBounds,
                                    pauseBackToTopRecording,
                                )
                            } else {
                                Modifier
                            }
                        ),
                ) {
                    HorizontalPager(
                        state = pagerState,
                        userScrollEnabled = navAnimationEnabled,
                        beyondViewportPageCount = 3,
                        modifier = Modifier
                            .fillMaxSize()
                            .then(if (liquidGlassEnabled) Modifier else Modifier.padding(innerPadding)),
                    ) { page ->
                        val pageLifecycleOwner = PlatformPageLifecycleOwner(
                            maxState = if (page == pagerState.targetPage) {
                                Lifecycle.State.RESUMED
                            } else {
                                Lifecycle.State.STARTED
                            }
                        )
                        CompositionLocalProvider(
                            LocalLifecycleOwner provides pageLifecycleOwner,
                            LocalBackToTopHost provides backToTopHost,
                            LocalBackToTopPage provides page,
                        ) {
                            page(page, pageContentPadding, selectTab)
                        }
                    }
                }
            }
            if (liquidGlassEnabled && !navHidden) {
                val homeHorizontal = HomeSettings.layoutFlow.collectAsStateWithLifecycle().value ==
                    HomeSettings.HomeLayout.Horizontal
                if (navAxis == NavAxis.Horizontal && !homeHorizontal) {
                    // scrim 只做轻量压暗（0.9 几乎不透明 → 玻璃模糊的内容全被盖住，观感=没区别）
                    val scrimColor = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.45f)
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(navBandExtent)
                            .align(Alignment.BottomCenter)
                            .background(Brush.verticalGradient(0f to Color.Transparent, 1f to scrimColor)),
                    )
                }
                Box(
                    modifier = if (navAxis == NavAxis.Horizontal) {
                        Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .windowInsetsPadding(WindowInsets.navigationBars)
                            .padding(horizontal = 16.dp)
                            .padding(bottom = NavMetrics.MARGIN_DP.dp)
                    } else {
                        Modifier
                            .align(Alignment.CenterStart)
                            .windowInsetsPadding(WindowInsets.systemBars)
                            .padding(vertical = 16.dp)
                            .padding(start = NavMetrics.MARGIN_DP.dp)
                    },
                ) {
                    FloatingNavBar(
                        backdrop = liquidBackdrop,
                        axis = navAxis,
                        selectedTabIndex = { pagerState.targetPage },
                        onTabSelected = selectTab,
                        tabs = glassTabs,
                        config = liquidGlassConfig,
                        interactive = { true },
                        actionItem = if (navLiveHidden) null else liveActionItem,
                        onActionClick = openLive,
                    )
                }
            }
            if (surfaceNavVisible && railMode) {
                NavigationRail(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .fillMaxHeight()
                        .windowInsetsPadding(WindowInsets.systemBars),
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    tabs.forEachIndexed { index, tab ->
                        if (!navLiveHidden && index == NavMetrics.actionSlotFor(tabs.size)) {
                            NavigationRailItem(
                                selected = false,
                                onClick = openLive,
                                icon = {
                                    Icon(
                                        painterResource(liveActionItem.iconRes),
                                        contentDescription = null,
                                    )
                                },
                                label = { Text(liveActionItem.label) },
                            )
                        }
                        NavigationRailItem(
                            selected = pagerState.currentPage == index,
                            onClick = { selectTab(index) },
                            icon = {
                                Icon(
                                    painterResource(tab.icon),
                                    contentDescription = stringResource(tab.labelRes),
                                )
                            },
                            label = { Text(stringResource(tab.labelRes)) },
                        )
                    }
                }
            }
            if (!navHidden) {
                BackToTopFabOverlay(
                    host = backToTopHost,
                    pageIndex = { pagerState.targetPage },
                    backdrop = backToTopBackdrop,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .windowInsetsPadding(WindowInsets.navigationBars)
                        .padding(end = 16.dp, bottom = backToTopBottomGap),
                )
            }
            SheetHost(sheetHost)
        }
    }
}
