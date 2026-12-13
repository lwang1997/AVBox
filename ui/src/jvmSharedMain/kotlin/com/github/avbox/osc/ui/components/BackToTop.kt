package com.github.avbox.osc.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.avbox.osc.ui.platform.GlassBackdrop
import com.github.avbox.osc.ui.platform.isPlatformGlassSupported
import com.github.avbox.osc.ui.platform.platformLayerBackdrop
import com.github.avbox.osc.ui.platform.rememberPlatformLayerBackdrop
import com.github.avbox.osc.ui.theme.LiquidGlassState
import com.github.avbox.ui.resources.Res
import com.github.avbox.ui.resources.common_back_to_top
import com.github.avbox.ui.resources.ic_arrow_up
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** 回到顶部时，条目索引超过这个值就直接跳，避免长列表里从几千条外慢慢滑回来。 */
private const val BackToTopJumpThreshold = 12

/** 至少滚过这么多屏才露出按钮：轻轻一拖、刚划出几行都不算。 */
private const val BackToTopThresholdViewports = 1.25f

private val BackToTopButtonSize = 48.dp
private val BackToTopIconSize = 22.dp

/** 小圆钮的折射上限：沿用大面板的"尺寸一半"会被扭成鱼眼。 */
private val BackToTopLensCap = 10.dp
private val BackToTopShadowRadius = 16.dp
private val BackToTopEdgePadding = 16.dp

/** 独立页（没有底部玻璃导航）自己录制背景时的右下角方块边长。 */
private val BackToTopCornerSide = 216.dp

/**
 * 距列表顶部的滚动距离（像素）。
 *
 * 列表项高度不齐，逐项累加不现实：用可见项的平均高度折算已滚过的条目。
 * 首个条目还停在视口里时（index == 0），直接取它的上偏移最准。
 */
private fun LazyListState.scrolledPx(): Int {
    val info = layoutInfo
    val first = info.visibleItemsInfo.firstOrNull() ?: return 0
    if (first.index == 0) return -first.offset
    val visible = info.visibleItemsInfo
    val average = visible.sumOf { it.size } / visible.size
    return -first.offset + first.index * average
}

/**
 * 网格版：item 索引按列宽折算成"行"。
 *
 * 列数取"同一 y 上最多的 item 数"——整行 span 的标题只要不占满整屏，就不会把列数带偏。
 */
private fun LazyGridState.scrolledPx(): Int {
    val info = layoutInfo
    val visible = info.visibleItemsInfo
    val first = visible.firstOrNull() ?: return 0
    if (first.index == 0) return -first.offset.y
    val rowsByTop = visible.groupBy { it.offset.y }
    val columns = rowsByTop.values.maxOfOrNull { it.size } ?: 1
    val averageRow = rowsByTop.values
        .map { row -> row.maxOf { it.size.height } }
        .average()
        .toInt()
        .coerceAtLeast(1)
    return -first.offset.y + (first.index / columns) * averageRow
}

private fun LazyListState.scrolledPastThreshold(): Boolean =
    scrolledPx() > layoutInfo.viewportSize.height * BackToTopThresholdViewports

private fun LazyGridState.scrolledPastThreshold(): Boolean =
    scrolledPx() > layoutInfo.viewportSize.height * BackToTopThresholdViewports

/**
 * 一页的「回到顶部」能力。
 *
 * 可见性与滚动动作由页面自己的滚动状态提供；主壳只负责在右下角画按钮，
 * 这样列表状态仍然留在页面（ViewModel / remember 一级），不需要上提到壳层。
 */
@Stable
class BackToTopTarget internal constructor(
    /** 是否已经滚过显示阈值（不是"能不能往回滚"）。 */
    val shouldShow: State<Boolean>,
    val scrollToTop: suspend () -> Unit,
)

/**
 * 主壳持有的注册表。
 *
 * 每一页可能同时有多层滚动容器（首页的推荐列表与分区网格、记录页的三个子 tab），
 * 所以按页维护一个栈：内层（后注册的）优先，外层随布局切换退场后自动回落到上一层。
 */
@Stable
class BackToTopHost internal constructor() {

    private val stacks = mutableStateMapOf<Int, List<BackToTopTarget>>()

    internal fun attach(page: Int, target: BackToTopTarget) {
        val current = stacks[page].orEmpty()
        if (current.any { it === target }) return
        stacks[page] = current + target
    }

    internal fun detach(page: Int, target: BackToTopTarget) {
        val current = stacks[page].orEmpty()
        if (current.none { it === target }) return
        val next = current.filterNot { it === target }
        if (next.isEmpty()) stacks.remove(page) else stacks[page] = next
    }

    /** 当前页最内层的滚动目标（内层列表优先）；没有注册返回 null。 */
    fun targetOf(page: Int): BackToTopTarget? = stacks[page]?.lastOrNull()
}

val LocalBackToTopHost = staticCompositionLocalOf<BackToTopHost?> { null }

/** 主壳给每个 pager 页注入的页序号，页面注册时按它归档。 */
val LocalBackToTopPage = staticCompositionLocalOf<Int?> { null }

@Composable
private fun BackToTopTargetEffect(
    shouldShow: () -> Boolean,
    scrollToTop: suspend () -> Unit,
) {
    val host = LocalBackToTopHost.current ?: return
    val page = LocalBackToTopPage.current ?: return
    val currentShouldShow = rememberUpdatedState(shouldShow)
    val currentScrollToTop = rememberUpdatedState(scrollToTop)
    val shouldShowState = remember(host, page) {
        derivedStateOf { currentShouldShow.value() }
    }
    val target = remember(host, page) {
        BackToTopTarget(
            shouldShow = shouldShowState,
            scrollToTop = { currentScrollToTop.value() },
        )
    }
    DisposableEffect(host, page, target) {
        host.attach(page, target)
        onDispose { host.detach(page, target) }
    }
}

private suspend fun scrollLazyListToTop(state: LazyListState) {
    if (state.firstVisibleItemIndex > BackToTopJumpThreshold) {
        state.scrollToItem(0)
    } else {
        state.animateScrollToItem(0)
    }
}

private suspend fun scrollLazyGridToTop(state: LazyGridState) {
    if (state.firstVisibleItemIndex > BackToTopJumpThreshold) {
        state.scrollToItem(0)
    } else {
        state.animateScrollToItem(0)
    }
}

/** 列表 / 网格接入「回到顶部」的方式：一行放在滚动状态旁边即可。 */
@Composable
fun BackToTopEffect(state: LazyListState) {
    BackToTopTargetEffect(
        shouldShow = { state.scrolledPastThreshold() },
        scrollToTop = { scrollLazyListToTop(state) },
    )
}

@Composable
fun BackToTopEffect(state: LazyGridState) {
    BackToTopTargetEffect(
        shouldShow = { state.scrolledPastThreshold() },
        scrollToTop = { scrollLazyGridToTop(state) },
    )
}

/**
 * 独立页面（不在主壳里，如分区列表）自带的「回到顶部」容器：
 * 录一小块右下角当玻璃背景，按钮浮在内容之上。
 */
@Composable
fun BackToTopBox(
    state: LazyGridState,
    modifier: Modifier = Modifier,
    bottomPadding: Dp = BackToTopEdgePadding,
    content: @Composable BoxScope.() -> Unit,
) {
    val visible = remember(state) { derivedStateOf { state.scrolledPastThreshold() } }
    BackToTopLayer(
        visible = visible,
        scrollToTop = { scrollLazyGridToTop(state) },
        modifier = modifier,
        bottomPadding = bottomPadding,
        content = content,
    )
}

@Composable
private fun BackToTopLayer(
    visible: State<Boolean>,
    scrollToTop: suspend () -> Unit,
    modifier: Modifier,
    bottomPadding: Dp,
    content: @Composable BoxScope.() -> Unit,
) {
    val backdrop = rememberPlatformLayerBackdrop()
    val glassControlsEnabled = LiquidGlassState.config.controlsEnabled && isPlatformGlassSupported()
    val cornerPx = with(LocalDensity.current) { BackToTopCornerSide.toPx() }
    val cornerBounds: (Size) -> Rect? = remember(cornerPx) {
        { size ->
            val side = cornerPx
            Rect(
                left = (size.width - side).coerceAtLeast(0f),
                top = (size.height - side).coerceAtLeast(0f),
                right = size.width,
                bottom = size.height,
            )
        }
    }
    // 按钮藏起来时暂停录制：既省掉一整遍内容绘制，也让状态一变就重录（draw 期读状态会触发重绘）
    val pauseRecording: () -> Boolean = remember(visible) { { !visible.value } }
    val scope = rememberCoroutineScope()
    Box(modifier = modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (glassControlsEnabled) {
                        Modifier.platformLayerBackdrop(backdrop, cornerBounds, pauseRecording)
                    } else {
                        Modifier
                    }
                ),
        ) {
            content()
        }
        BackToTopFab(
            visible = visible,
            backdrop = if (glassControlsEnabled) backdrop else null,
            onClick = { scope.launch { scrollToTop() } },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(end = BackToTopEdgePadding, bottom = bottomPadding),
        )
    }
}

/** 主壳右下角的悬浮按钮：只在当前页偏离顶部时出现。 */
@Composable
fun BackToTopFabOverlay(
    host: BackToTopHost,
    pageIndex: () -> Int,
    backdrop: GlassBackdrop?,
    modifier: Modifier = Modifier,
) {
    val target = host.targetOf(pageIndex())
    val visible = remember(target) { derivedStateOf { target?.shouldShow?.value == true } }
    val scope = rememberCoroutineScope()
    BackToTopFab(
        visible = visible,
        backdrop = backdrop,
        onClick = { target?.let { scope.launch { it.scrollToTop() } } },
        modifier = modifier,
    )
}

@Composable
private fun BackToTopFab(
    visible: State<Boolean>,
    backdrop: GlassBackdrop?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = visible.value,
        modifier = modifier,
        enter = fadeIn(animationSpec = tween(180)) +
            scaleIn(animationSpec = tween(220), initialScale = 0.82f),
        exit = fadeOut(animationSpec = tween(140)) +
            scaleOut(animationSpec = tween(160), targetScale = 0.9f),
    ) {
        val description = stringResource(Res.string.common_back_to_top)
        Box(
            modifier = Modifier
                .size(BackToTopButtonSize)
                .glassSurface(
                    backdrop = backdrop,
                    shape = CircleShape,
                    fallbackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    lensCap = BackToTopLensCap,
                    shadowRadius = BackToTopShadowRadius,
                )
                .clickable(role = Role.Button, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(Res.drawable.ic_arrow_up),
                contentDescription = description,
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(BackToTopIconSize),
            )
        }
    }
}
