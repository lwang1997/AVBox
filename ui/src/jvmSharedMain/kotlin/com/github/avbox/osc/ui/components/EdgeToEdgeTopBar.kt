package com.github.avbox.osc.ui.components

import com.github.avbox.osc.ui.theme.GLASS_BACKDROP_BAND_MARGIN_DP

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.ui.theme.LiquidGlassState
import com.github.avbox.osc.ui.platform.GlassBackdrop
import com.github.avbox.osc.ui.platform.rememberPlatformLayerBackdrop
import com.github.avbox.osc.ui.platform.platformDrawBackdrop
import com.github.avbox.osc.ui.platform.platformLayerBackdrop
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import com.github.avbox.osc.ui.platform.statusBarInsetsIgnoringVisibility
import com.github.avbox.osc.ui.platform.isPlatformGlassSupported
import com.github.avbox.osc.ui.platform.platformTopBarChromeAlwaysOn

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppTopBarScaffold(
    titleContent: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainer,
    navigationIcon: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    /**
     * 顶栏是否随滚动折叠收起。默认 `null` = 按有没有返回按钮推断：
     * 无返回按钮（tab 页 / 首页）可折叠；有返回按钮的页面**不折叠**——
     * 折叠会把返回键一起收掉，页面回不去。
     */
    collapseEnabled: Boolean? = null,
    /**
     * 内容滚到顶栏下方时是否给顶栏加毛玻璃背幕。默认跟随 [collapseEnabled]：
     * 只有「默认固定」的顶栏才加。显式固定（`collapseEnabled = false`）的页面要毛玻璃
     * 需单独传 `true`——首页、搜索页这类原本就固定的界面刻意不加，保持原观感。
     */
    frostedChrome: Boolean = collapseEnabled == null,
    topBarStartInset: Dp = 0.dp,
    /** 顶栏整体再向下让开的高度（桌面端自绘标题栏压住内容时用，手机端恒为 0）。 */
    topBarTopInset: Dp = 0.dp,
    topScrimEnabled: Boolean = true,
    /** 顶栏是否完全展开；供内容区判断下拉刷新是否应接管手势。 */
    topBarExpandedState: MutableState<Boolean>? = null,
    content: @Composable androidx.compose.foundation.layout.BoxScope.(topPadding: androidx.compose.ui.unit.Dp, bottomPadding: androidx.compose.ui.unit.Dp) -> Unit,
) {
    val shouldCollapse = collapseEnabled ?: (navigationIcon == null)
    val scrollBehavior = if (shouldCollapse) {
        TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    } else {
        TopAppBarDefaults.pinnedScrollBehavior()
    }
    if (topBarExpandedState != null) {
        LaunchedEffect(scrollBehavior.state) {
            snapshotFlow { scrollBehavior.state.collapsedFraction < 0.02f }
                .collect { topBarExpandedState.value = it }
        }
    }
    val glassConfig = LiquidGlassState.config
    val glassSupported = isPlatformGlassSupported()
    val glassEnabled = glassConfig.controlsEnabled && glassSupported
    val glassColor by rememberUpdatedState(containerColor)
    val glassOnDraw: ContentDrawScope.() -> Unit = remember {
        { drawRect(glassColor); drawContent() }
    }
    val glassBackdrop = rememberPlatformLayerBackdrop(onDraw = glassOnDraw)
    val pauseGlassRecording = LocalTopBarGlassPauseRecording.current

    // 毛玻璃背幕只挂给「固定显示」的顶栏：仍可折叠的页面滚起来顶栏会整条收走，没有可模糊的对象。
    // 首页、搜索页虽然固定，但本轮刻意保持原观感（frostedChrome 默认 false），只有记录 / 追剧
    // 与带返回键的二级页显式开启。
    val frostedChromeEnabled = frostedChrome && !shouldCollapse
    // 桌面端鼠标滚轮不派发 nestedScroll，位移永远攒不到阈值 → 毛玻璃改为常驻（见平台 actual）
    val frostedAlwaysOn = platformTopBarChromeAlwaysOn()
    val overlapPx = remember { mutableFloatStateOf(0f) }
    val overlapConnection = remember {
        object : NestedScrollConnection {
            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (frostedChromeEnabled && consumed.y != 0f) {
                    overlapPx.floatValue = (overlapPx.floatValue - consumed.y).coerceAtLeast(0f)
                }
                return Offset.Zero
            }
        }
    }
    val density = LocalDensity.current
    val overlapThresholdPx = with(density) { TOP_BAR_OVERLAP_THRESHOLD_DP.dp.toPx() }
    val contentUnderBar by remember(overlapThresholdPx) {
        derivedStateOf { overlapPx.floatValue > overlapThresholdPx }
    }
    val frostedChromeAlpha = animateFloatAsState(
        targetValue = if (frostedChromeEnabled && (frostedAlwaysOn || contentUnderBar)) 1f else 0f,
        animationSpec = tween(durationMillis = TOP_BAR_CHROME_FADE_MS),
        label = "topBarFrostedChrome",
    )
    val showFrostedChrome by remember {
        derivedStateOf { frostedChromeAlpha.value > 0.001f }
    }

    Scaffold(
        modifier = modifier
            .then(if (frostedChromeEnabled) Modifier.nestedScroll(overlapConnection) else Modifier)
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        containerColor = containerColor,
        topBar = {
            CompositionLocalProvider(
                LocalTopBarGlassBackdrop provides glassBackdrop.takeIf { glassEnabled }
            ) {
                Box(modifier = Modifier.fillMaxWidth()) {
                    if (showFrostedChrome) {
                        TopBarFrostedChrome(
                            backdrop = glassBackdrop.takeIf { glassSupported },
                            containerColor = containerColor,
                            alpha = { frostedChromeAlpha.value },
                            modifier = Modifier.matchParentSize(),
                        )
                    }
                    TopAppBar(
                        modifier = Modifier
                            .windowInsetsPadding(statusBarInsetsIgnoringVisibility())
                            .padding(top = topBarTopInset, start = topBarStartInset),
                        windowInsets = WindowInsets(0, 0, 0, 0),
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = Color.Transparent,
                            scrolledContainerColor = Color.Transparent,
                        ),
                        title = titleContent,
                        navigationIcon = {
                            if (navigationIcon != null) {
                                Box(modifier = Modifier.padding(start = 12.dp)) { navigationIcon() }
                            }
                        },
                        actions = {
                            Row(modifier = Modifier.padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                actions()
                            }
                        },
                        scrollBehavior = scrollBehavior,
                    )
                }
            }
        },
    ) { padding ->
        val topPadding = padding.calculateTopPadding()
        val glassBandHeight = topPadding + GLASS_BACKDROP_BAND_MARGIN_DP.dp
        val glassBounds: (Size) -> Rect? = remember(density, glassBandHeight, containerColor) {
            { size -> Rect(0f, 0f, size.width, with(density) { glassBandHeight.toPx() }) }
        }
        Box(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (glassEnabled || frostedChromeEnabled) {
                            Modifier.platformLayerBackdrop(glassBackdrop, glassBounds, pauseGlassRecording)
                        } else {
                            Modifier
                        }
                    ),
            ) {
                content(
                    topPadding,
                    padding.calculateBottomPadding(),
                )
            }
            if (topScrimEnabled) {
                TopScrim(height = topPadding)
            }
        }
    }
}

/** 判定「内容已经滚到顶栏下方」的位移阈值（dp），避免滚轮抖动误触发。 */
private const val TOP_BAR_OVERLAP_THRESHOLD_DP = 1f

/** 顶栏毛玻璃淡入淡出时长（ms）。 */
private const val TOP_BAR_CHROME_FADE_MS = 180

/**
 * 顶栏毛玻璃底（iOS 26/27 液态玻璃风格）。
 *
 * 采样 [backdrop]（页面内容录制层）对顶栏区域做高斯模糊 + 饱和度/对比度调色，
 * 再叠一层随主题的半透明材质着色；整个面板再套竖向 `DstIn` 渐变遮罩（上浓下淡，
 * 底部渐隐与内容无缝衔接）；[alpha] 由滚动状态驱动淡入淡出。
 * 旧系统不支持玻璃时退化为近不透明纯色，同样能挡住与内容的文字重叠。
 */
@Composable
private fun TopBarFrostedChrome(
    backdrop: GlassBackdrop?,
    containerColor: Color,
    alpha: () -> Float,
    modifier: Modifier = Modifier,
) {
    val config = LiquidGlassState.config
    val density = LocalDensity.current
    val tintAlpha = (0.52f + 0.36f * config.translucency).coerceIn(0.45f, 0.92f)
    // 上浓下淡：顶栏上部完全模糊挡住内容，越往下越透，底部与原内容无缝衔接（去掉硬边分割线）。
    val fadeAndMask = Modifier
        .graphicsLayer {
            this.alpha = alpha()
            compositingStrategy = CompositingStrategy.Offscreen
        }
        .drawWithContent {
            drawContent()
            drawRect(
                brush = Brush.verticalGradient(
                    0.00f to Color.Black,
                    TOP_BAR_CHROME_HOLD_FRACTION to Color.Black,
                    1.00f to Color.Transparent,
                ),
                blendMode = BlendMode.DstIn,
            )
        }
    if (backdrop == null) {
        Box(
            modifier = modifier
                .then(fadeAndMask)
                .background(containerColor.copy(alpha = 0.94f))
        )
        return
    }
    val blurPx = with(density) {
        (config.blurDp * TOP_BAR_BLUR_SCALE)
            .coerceAtMost(TOP_BAR_BLUR_MAX_DP)
            .dp
            .toPx()
    }
    Box(
        modifier = modifier
            .then(fadeAndMask)
            .platformDrawBackdrop(
                backdrop = backdrop,
                shape = { RectangleShape },
                effects = {
                    colorControls(
                        brightness = config.contentBrightness,
                        contrast = config.contentContrast,
                        saturation = config.contentSaturation,
                    )
                    blur(blurPx)
                },
                highlight = null,
                shadow = null,
                onDrawSurface = { drawRect(containerColor.copy(alpha = tintAlpha)) },
            )
    )
}

/** 竖向渐隐起点：顶栏上部这一比例保持满强度模糊，往下线性淡出到透明。 */
private const val TOP_BAR_CHROME_HOLD_FRACTION = 0.55f

/** 顶栏模糊半径相对液态玻璃配置 `blurDp` 的放大倍率（5dp 默认值对顶栏太轻）。 */
private const val TOP_BAR_BLUR_SCALE = 3f

/** 顶栏模糊半径上限（dp），避免用户把全局模糊拉满时顶栏糊成一片。 */
private const val TOP_BAR_BLUR_MAX_DP = 48f

@Composable
fun TopScrim(
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.surfaceContainer,
    height: Dp = with(androidx.compose.ui.platform.LocalDensity.current) {
        (statusBarInsetsIgnoringVisibility().getTop(this) * 1.2f).toDp()
    },
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .background(
                Brush.verticalGradient(
                    0f to color.copy(alpha = 0.95f),
                    0.5f to color.copy(alpha = 0.7f),
                    1f to Color.Transparent,
                )
            ),
    )
}

@Composable
fun TopBarActionBox(
    iconRes: DrawableResource,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    fallbackColor: Color = MaterialTheme.colorScheme.surfaceBright,
) {
    Box(
        modifier = modifier
            .size(40.dp)
            .glassTopBarSurface(CircleShape, fallbackColor)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(22.dp),
        )
    }
}
