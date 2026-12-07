@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.github.avbox.osc.ui

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.github.avbox.osc.R
import com.github.avbox.osc.ui.base.BaseActivity
import com.github.avbox.osc.ui.theme.AVBoxTheme
import com.github.avbox.osc.ui.theme.enableTransparentEdgeToEdge
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import org.jetbrains.compose.resources.stringResource
import com.github.avbox.ui.resources.*

/** pics:// 漫画阅读页：条漫连续滚动 / 左右翻页 + 缩放 + 章节切换 + 进度记忆。 */
class PictureActivity : BaseActivity() {

    private val vm: PictureViewModel by lazy { ViewModelProvider(this)[PictureViewModel::class.java] }

    companion object {
        fun start(context: Context, session: PictureSession) {
            context.startActivity(session.toIntent(context))
        }
    }

    override fun keepStatusBarHidden(): Boolean = true

    override fun init() {
        val session = PictureSession.fromIntent(intent)
        if (session == null) {
            finish()
            return
        }
        enableTransparentEdgeToEdge()
        vm.start(session)
        findViewById<ComposeView>(R.id.compose_view).setContent {
            AVBoxTheme(manageStatusBarIcons = false) {
                PictureReaderScreen(vm = vm, onClose = { finish() })
            }
        }
    }

    override fun onPause() {
        super.onPause()
        vm.saveProgress()
    }
}

@Composable
private fun PictureReaderScreen(vm: PictureViewModel, onClose: () -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val verticalState = rememberLazyListState()
    val pagerState = rememberPagerState(pageCount = { state.images.size })
    val scope = rememberCoroutineScope()
    var chromeVisible by remember { mutableStateOf(true) }
    var showChapters by remember { mutableStateOf(false) }
    var jumpTarget by remember { mutableStateOf<Int?>(null) }
    var jumping by remember { mutableStateOf(false) }

    BackHandler(onBack = onClose)

    // WebView 模式（插件自带阅读器）：本页让位，自动关闭回到详情页。
    LaunchedEffect(state.dismiss) {
        if (state.dismiss) onClose()
    }

    // 章节切换、首屏恢复、阅读模式切换后都把视图定位到目标页。
    LaunchedEffect(state.vertical, state.chapterIndex, state.images) {
        if (state.images.isEmpty()) {
            jumpTarget = null
            return@LaunchedEffect
        }
        val target = (jumpTarget ?: state.page).coerceIn(0, state.images.lastIndex)
        jumping = true
        try {
            if (state.vertical) {
                if (verticalState.firstVisibleItemIndex != target) verticalState.scrollToItem(target)
            } else {
                if (pagerState.currentPage != target) pagerState.scrollToPage(target)
            }
        } finally {
            jumping = false
        }
        jumpTarget = null
    }

    // 滚动时回报当前页；定位过程中忽略，避免把目标页覆盖成 0。
    LaunchedEffect(state.vertical) {
        if (state.vertical) {
            snapshotFlow { verticalState.firstVisibleItemIndex }.collect {
                if (!jumping) vm.onPageChanged(it)
            }
        } else {
            snapshotFlow { pagerState.currentPage }.collect {
                if (!jumping) vm.onPageChanged(it)
            }
        }
    }

    fun scrollToPage(page: Int) {
        scope.launch {
            jumping = true
            try {
                if (state.vertical) verticalState.scrollToItem(page) else pagerState.scrollToPage(page)
            } finally {
                jumping = false
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            // 章末继续翻 → 自动切下一章：手势起点已在章末、单指向前拖过阈值、
            // 且拖动确实被阅读器接管（或谁都没接管 = 翻到头了）时，松手进入下一章。
            // 多指缩放、已放大后的平移、进度条/章节面板的拖动都会被排除。
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (state.images.isEmpty() || !state.hasNextChapter) return@awaitEachGesture
                    val atEnd = if (state.vertical) {
                        !verticalState.canScrollForward
                    } else {
                        pagerState.currentPage >= state.images.lastIndex
                    }
                    if (!atEnd) return@awaitEachGesture
                    val threshold = viewConfiguration.touchSlop * 2f
                    var dx = 0f
                    var dy = 0f
                    var multiTouch = false
                    var prevScrolling = verticalState.isScrollInProgress || pagerState.isScrollInProgress
                    var sawNewScroll = false
                    var sawConsumed = down.isConsumed
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.changes.size > 1) {
                            multiTouch = true
                            break
                        }
                        // Main pass 由子节点先处理：同一条事件里读到的滚动/消费状态已包含阅读器的动作。
                        val scrolling = verticalState.isScrollInProgress || pagerState.isScrollInProgress
                        if (scrolling && !prevScrolling) sawNewScroll = true
                        prevScrolling = scrolling
                        event.changes.forEach { if (it.isConsumed) sawConsumed = true }
                        val change = event.changes.firstOrNull { it.id == down.id }
                        if (change == null || !change.pressed) break
                        dx += change.position.x - change.previousPosition.x
                        dy += change.position.y - change.previousPosition.y
                    }
                    if (multiTouch) return@awaitEachGesture
                    // 阅读器接管了这次拖动，或谁都没接管（翻到头谁也动不了）才算「继续翻」；
                    // 被进度条/放大平移等别的控件消费掉的不算。
                    if (sawConsumed && !sawNewScroll) return@awaitEachGesture
                    val forward = if (state.vertical) -dy else -dx
                    if (forward <= threshold) return@awaitEachGesture
                    val stillAtEnd = if (state.vertical) {
                        !verticalState.canScrollForward
                    } else {
                        pagerState.currentPage >= state.images.lastIndex
                    }
                    if (stillAtEnd) vm.nextChapter()
                }
            },
    ) {
        if (state.images.isNotEmpty()) {
            if (state.vertical) {
                VerticalReader(
                    images = state.images,
                    listState = verticalState,
                    onTap = { chromeVisible = !chromeVisible },
                )
            } else {
                PagedReader(
                    images = state.images,
                    pagerState = pagerState,
                    onTap = { chromeVisible = !chromeVisible },
                )
            }
        }

        if (state.loading) {
            CircularProgressIndicator(
                color = Color.White,
                modifier = Modifier.align(Alignment.Center),
            )
        } else if (state.failed) {
            ReaderError(onRetry = vm::retry, modifier = Modifier.align(Alignment.Center))
        }

        AnimatedVisibility(
            visible = chromeVisible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            ReaderTopBar(
                state = state,
                onClose = onClose,
                onToggleMode = {
                    jumpTarget = state.page
                    vm.toggleMode()
                },
                onOpenChapters = { showChapters = true },
            )
        }

        AnimatedVisibility(
            visible = chromeVisible,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            ReaderBottomBar(
                state = state,
                sliderPosition = state.page,
                onSeek = { page ->
                    vm.onPageChanged(page)
                    scrollToPage(page)
                },
                onPrevChapter = vm::previousChapter,
                onNextChapter = vm::nextChapter,
            )
        }
    }

    if (showChapters) {
        ModalBottomSheet(
            onDismissRequest = { showChapters = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Text(
                text = stringResource(Res.string.picture_reader_chapters),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            )
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.6f)
                    .navigationBarsPadding(),
            ) {
                itemsIndexed(state.chapters) { index, chapter ->
                    val selected = index == state.chapterIndex
                    Text(
                        text = chapter.name.ifBlank { (index + 1).toString() },
                        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                showChapters = false
                                vm.selectChapter(index)
                            }
                            .padding(horizontal = 20.dp, vertical = 14.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun VerticalReader(images: List<String>, listState: LazyListState, onTap: () -> Unit) {
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
    ) {
        itemsIndexed(images, key = { index, url -> "$index|$url" }) { _, url ->
            VerticalPage(url = url, onTap = onTap)
        }
        item(key = "reader-bottom-space") {
            Spacer(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .height(12.dp),
            )
        }
    }
}

@Composable
private fun VerticalPage(url: String, onTap: () -> Unit) {
    var ratio by remember(url) { mutableFloatStateOf(0f) }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (ratio > 0f) Modifier.aspectRatio(ratio) else Modifier.height(280.dp))
            .clipToBounds(),
    ) {
        ZoomableImage(
            url = url,
            contentScale = ContentScale.FillWidth,
            onTap = onTap,
            onIntrinsicRatio = { ratio = it },
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Composable
private fun PagedReader(images: List<String>, pagerState: PagerState, onTap: () -> Unit) {
    HorizontalPager(
        state = pagerState,
        modifier = Modifier.fillMaxSize(),
    ) { page ->
        val url = images.getOrNull(page) ?: return@HorizontalPager
        ZoomableImage(
            url = url,
            contentScale = ContentScale.Fit,
            onTap = onTap,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Composable
private fun ZoomableImage(
    url: String,
    contentScale: ContentScale,
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
    onIntrinsicRatio: ((Float) -> Unit)? = null,
) {
    var scale by remember(url) { mutableFloatStateOf(1f) }
    var offset by remember(url) { mutableStateOf(Offset.Zero) }
    val context = LocalPlatformContext.current
    AsyncImage(
        model = ImageRequest.Builder(context)
            .data(url)
            .crossfade(true)
            .build(),
        contentDescription = null,
        contentScale = contentScale,
        onSuccess = { result ->
            val size = result.painter.intrinsicSize
            if (onIntrinsicRatio != null && size.width > 0f && size.height > 0f) {
                onIntrinsicRatio(size.width / size.height)
            }
        },
        modifier = modifier
            .pointerInput(url) {
                // 双指缩放或已放大时才接管手势，否则单指拖动留给翻页/滚动。
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    var multiTouch = false
                    do {
                        val event = awaitPointerEvent()
                        if (event.changes.count { it.pressed } >= 2) multiTouch = true
                        if (multiTouch || scale > 1f) {
                            val zoomChange = event.calculateZoom()
                            val panChange = event.calculatePan()
                            if (zoomChange != 1f) {
                                scale = (scale * zoomChange).coerceIn(1f, 4f)
                            }
                            offset = clampOffset(offset + panChange, scale, size)
                            event.changes.forEach { it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
            .pointerInput(url) {
                detectTapGestures(
                    onTap = { onTap() },
                    onDoubleTap = {
                        if (scale > 1f) {
                            scale = 1f
                            offset = Offset.Zero
                        } else {
                            scale = 2f
                            offset = clampOffset(offset, scale, size)
                        }
                    },
                )
            }
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationX = offset.x
                translationY = offset.y
            },
    )
}

@Composable
private fun ReaderTopBar(
    state: PictureViewModel.State,
    onClose: () -> Unit,
    onToggleMode: () -> Unit,
    onOpenChapters: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    listOf(Color.Black.copy(alpha = 0.78f), Color.Transparent),
                ),
            )
            .statusBarsPadding()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {},
            )
            .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onClose) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = stringResource(Res.string.common_back),
                tint = Color.White,
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = state.title,
                color = Color.White,
                fontSize = 15.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = state.chapterName,
                color = Color.White.copy(alpha = 0.7f),
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = if (state.images.isEmpty()) "" else "${state.page + 1} / ${state.images.size}",
            color = Color.White,
            fontSize = 12.sp,
            modifier = Modifier.padding(horizontal = 8.dp),
        )
        Text(
            text = stringResource(
                if (state.vertical) R.string.picture_reader_mode_vertical else R.string.picture_reader_mode_paged,
            ),
            color = Color.White,
            fontSize = 12.sp,
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .background(Color.White.copy(alpha = 0.18f))
                .clickable(onClick = onToggleMode)
                .padding(horizontal = 10.dp, vertical = 5.dp),
        )
        IconButton(onClick = onOpenChapters) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.List,
                contentDescription = stringResource(Res.string.picture_reader_chapters),
                tint = Color.White,
            )
        }
    }
}

@Composable
private fun ReaderBottomBar(
    state: PictureViewModel.State,
    sliderPosition: Int,
    onSeek: (Int) -> Unit,
    onPrevChapter: () -> Unit,
    onNextChapter: () -> Unit,
) {
    var dragging by remember { mutableStateOf<Float?>(null) }
    val lastIndex = (state.images.size - 1).coerceAtLeast(0)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f)),
                ),
            )
            .navigationBarsPadding()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {},
            )
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        if (state.images.size > 1) {
            Slider(
                value = (dragging ?: sliderPosition.toFloat()).coerceIn(0f, lastIndex.toFloat()),
                onValueChange = { dragging = it },
                onValueChangeFinished = {
                    val page = dragging?.roundToInt() ?: sliderPosition
                    dragging = null
                    if (page != sliderPosition) onSeek(page)
                },
                valueRange = 0f..lastIndex.toFloat(),
                steps = (lastIndex - 1).coerceAtLeast(0),
                colors = SliderDefaults.colors(
                    thumbColor = Color.White,
                    activeTrackColor = Color.White,
                    inactiveTrackColor = Color.White.copy(alpha = 0.3f),
                ),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(
                onClick = onPrevChapter,
                enabled = state.hasPrevChapter,
                colors = ButtonDefaults.textButtonColors(
                    contentColor = Color.White,
                    disabledContentColor = Color.White.copy(alpha = 0.3f),
                ),
            ) {
                Text(stringResource(Res.string.picture_reader_prev_chapter))
            }
            Text(
                text = state.chapterName,
                color = Color.White.copy(alpha = 0.7f),
                fontSize = 12.sp,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = onNextChapter,
                enabled = state.hasNextChapter,
                colors = ButtonDefaults.textButtonColors(
                    contentColor = Color.White,
                    disabledContentColor = Color.White.copy(alpha = 0.3f),
                ),
            ) {
                Text(stringResource(Res.string.picture_reader_next_chapter))
            }
        }
    }
}

@Composable
private fun ReaderError(onRetry: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(Res.string.picture_reader_failed),
            color = Color.White,
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
        )
        TextButton(onClick = onRetry) {
            Text(text = stringResource(Res.string.common_retry), color = Color.White)
        }
    }
}

private fun clampOffset(offset: Offset, scale: Float, size: IntSize): Offset {
    if (scale <= 1f || size.width <= 0 || size.height <= 0) return Offset.Zero
    val maxX = size.width * (scale - 1f) / 2f
    val maxY = size.height * (scale - 1f) / 2f
    return Offset(offset.x.coerceIn(-maxX, maxX), offset.y.coerceIn(-maxY, maxY))
}
