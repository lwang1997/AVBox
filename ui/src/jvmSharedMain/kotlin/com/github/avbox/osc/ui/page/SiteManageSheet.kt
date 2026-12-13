package com.github.avbox.osc.ui.page

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.github.avbox.osc.bean.SourceBean
import com.github.avbox.osc.ui.components.AVBoxBottomSheet
import com.github.avbox.osc.ui.components.SettingsCard
import com.github.avbox.osc.ui.components.SettingsCardPosition
import com.github.avbox.osc.ui.components.SettingsGroup
import com.github.avbox.osc.ui.components.SettingsRow
import com.github.avbox.osc.ui.components.SettingsSwitch
import com.github.avbox.ui.resources.Res
import com.github.avbox.ui.resources.common_cancel
import com.github.avbox.ui.resources.common_confirm
import com.github.avbox.ui.resources.icon_lock
import com.github.avbox.ui.resources.icon_unlock
import com.github.avbox.ui.resources.settings_site_manage
import com.github.avbox.ui.resources.site_manage_hide
import com.github.avbox.ui.resources.site_manage_locked
import com.github.avbox.ui.resources.site_manage_order_hint
import com.github.avbox.ui.resources.site_manage_password_change
import com.github.avbox.ui.resources.site_manage_password_clear
import com.github.avbox.ui.resources.site_manage_password_hint
import com.github.avbox.ui.resources.site_manage_password_set
import com.github.avbox.ui.resources.site_manage_password_title
import com.github.avbox.ui.resources.site_manage_password_wrong
import com.github.avbox.ui.resources.site_manage_protected
import com.github.avbox.ui.resources.site_manage_reset_order
import com.github.avbox.ui.resources.site_manage_set_password
import com.github.avbox.ui.resources.site_manage_unlock
import com.github.avbox.ui.resources.site_manage_unlocked
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

/**
 * 站点管理面板的展示状态（桌面端 / 手机端共用）。
 *
 * [sources] 是**全部**站点（含被隐藏、被密码保护的），已按保存的顺序排列；
 * 首页源抽屉用的是另一份过滤后的列表，两者不要混用。
 */
data class SiteManageUiState(
    val sources: List<SourceBean> = emptyList(),
    val hidden: Set<String> = emptySet(),
    val protectedSites: Set<String> = emptySet(),
    val hasPassword: Boolean = false,
    val unlocked: Boolean = false,
)

/**
 * 订阅源站点管理：上移 / 下移排序、隐藏站点、密码保护站点。
 *
 * 组件只维护临时 UI 状态，所有持久化都通过回调交给宿主（不直接写别人的状态）。
 */
@Composable
fun SiteManageSheet(
    state: SiteManageUiState,
    onReorder: (List<String>) -> Unit,
    onToggleHidden: (String, Boolean) -> Unit,
    onToggleProtected: (String, Boolean) -> Unit,
    onSetPassword: (String) -> Unit,
    onUnlock: (String) -> Boolean,
    onLock: () -> Unit,
    onDismissRequest: () -> Unit,
) {
    var dialogMode by remember { mutableStateOf<PasswordDialogMode?>(null) }
    var pendingProtectedKey by remember { mutableStateOf<String?>(null) }

    fun openPasswordDialog(mode: PasswordDialogMode, pendingKey: String? = null) {
        pendingProtectedKey = pendingKey
        dialogMode = mode
    }

    AVBoxBottomSheet(
        onDismissRequest = onDismissRequest,
        title = stringResource(Res.string.settings_site_manage),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        isScrollable = false,
        // 密码输入时把面板整体抬到键盘上方，否则底部内容会被键盘压没
        modifier = Modifier.imePadding(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            val editMode = dialogMode
            if (editMode != null) {
                // 密码编辑放在面板内联展示：SheetHost 只有一个槽位，嵌套弹窗会把面板顶掉
                SettingsGroup(
                    title = stringResource(Res.string.site_manage_password_title),
                    modifier = Modifier.padding(horizontal = 16.dp),
                ) {
                    SettingsCard(
                        position = SettingsCardPosition.SINGLE,
                        color = MaterialTheme.colorScheme.surfaceBright,
                    ) {
                        InlinePasswordEditor(
                            mode = editMode,
                            canClear = state.hasPassword && editMode == PasswordDialogMode.Set,
                            onCancel = {
                                dialogMode = null
                                pendingProtectedKey = null
                            },
                            onConfirmClear = {
                                onSetPassword("")
                                dialogMode = null
                                pendingProtectedKey = null
                            },
                            onConfirmSet = { password ->
                                onSetPassword(password)
                                pendingProtectedKey?.let { onToggleProtected(it, true) }
                                dialogMode = null
                                pendingProtectedKey = null
                            },
                            onConfirmUnlock = { password ->
                                val ok = onUnlock(password)
                                if (ok) dialogMode = null
                                ok
                            },
                        )
                    }
                }
            } else {
                SettingsGroup(
                    title = stringResource(Res.string.site_manage_password_title),
                    modifier = Modifier.padding(horizontal = 16.dp),
                ) {
                SettingsCard(
                    position = SettingsCardPosition.SINGLE,
                    color = MaterialTheme.colorScheme.surfaceBright,
                ) {
                    SettingsRow(
                        title = stringResource(
                            if (state.hasPassword) Res.string.site_manage_password_change
                            else Res.string.site_manage_set_password,
                        ),
                        subtitle = stringResource(Res.string.site_manage_password_hint),
                        leadingIconRes = Res.drawable.icon_lock,
                        onClick = { openPasswordDialog(PasswordDialogMode.Set) },
                    )
                }
                if (state.hasPassword) {
                    SettingsCard(
                        position = SettingsCardPosition.SINGLE,
                        color = MaterialTheme.colorScheme.surfaceBright,
                    ) {
                        if (state.unlocked) {
                            SettingsRow(
                                title = stringResource(Res.string.site_manage_unlocked),
                                subtitle = stringResource(Res.string.site_manage_password_set),
                                leadingIconRes = Res.drawable.icon_unlock,
                                onClick = onLock,
                                showChevron = false,
                            )
                        } else {
                            SettingsRow(
                                title = stringResource(Res.string.site_manage_unlock),
                                subtitle = stringResource(Res.string.site_manage_locked),
                                leadingIconRes = Res.drawable.icon_lock,
                                onClick = { openPasswordDialog(PasswordDialogMode.Unlock) },
                            )
                        }
                    }
                }
            }
        }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 24.dp, end = 12.dp, top = 8.dp, bottom = 4.dp),
            ) {
                Text(
                    text = stringResource(Res.string.site_manage_order_hint),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                if (state.sources.isNotEmpty()) {
                    TextButton(onClick = { onReorder(emptyList()) }) {
                        Text(
                            text = stringResource(Res.string.site_manage_reset_order),
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
            }

            // 排序：按住右侧把手可直接拖动，行内长按也可以拖动。
            // 被拖卡片用 overlay 跟手绘制，其余行只按「槽位差值」做位移，让位动画由 Animatable 播放，
            // 顺序变化时能看到连续移位，也不会出现位移折算导致的卡片被「钉住」问题。
            val ids = remember(state.sources) { stableIds(state.sources) }
            val beanById = remember(state.sources, ids) { ids.zip(state.sources).toMap() }

            /** 逻辑顺序：拖动时实时变化，决定每一行的视觉槽位 */
            var orderedIds by remember { mutableStateOf(ids) }

            /** 布局顺序：拖动期间保持不变，行只靠位移换位，避免顺序变化打断动画 */
            var layoutIds by remember { mutableStateOf(ids) }

            /** 布局顺序重置时 +1，各行据此直接吸附到目标位移，避免重排后回弹 */
            var layoutEpoch by remember { mutableStateOf(0) }

            var draggingId by remember { mutableStateOf<String?>(null) }

            /** 松手后的落位动画：卡片先滑回槽位，再把显示交还给列表条目 */
            var landing by remember { mutableStateOf(false) }

            /** 手指在列表视口内的 y（不是内容坐标） */
            var pointerY by remember { mutableStateOf(0f) }
            var dragGrabOffset by remember { mutableStateOf(0f) }
            var viewportHeightPx by remember { mutableStateOf(0) }
            val heights = remember { mutableStateMapOf<String, Int>() }
            val scrollState = rememberScrollState()
            val haptic = LocalHapticFeedback.current
            val density = LocalDensity.current
            val handleZonePx = with(density) { 72.dp.toPx() }
            val spacingPx = with(density) { 8.dp.toPx() }
            val latestBeanById by rememberUpdatedState(beanById)
            val latestOnReorder by rememberUpdatedState(onReorder)

            LaunchedEffect(ids) {
                if (draggingId == null) {
                    orderedIds = ids
                    layoutIds = ids
                    layoutEpoch++
                }
            }

            fun rowHeight(id: String): Float =
                (heights[id] ?: heights.values.firstOrNull() ?: 0).toFloat()

            /** 按顺序累加行高，得到每一行在内容坐标里的顶部位置 */
            fun slotTops(order: List<String>): Map<String, Float> {
                var y = 0f
                val tops = HashMap<String, Float>(order.size)
                order.forEach { id ->
                    tops[id] = y
                    y += rowHeight(id) + spacingPx
                }
                return tops
            }

            /** 被拖卡片中心落在哪个槽位 */
            fun targetIndexFor(contentCenterY: Float): Int {
                var y = 0f
                var last = 0
                orderedIds.forEachIndexed { index, id ->
                    val height = rowHeight(id)
                    if (contentCenterY < y + height / 2f) return index
                    last = index
                    y += height + spacingPx
                }
                return last
            }

            /** 按手指位置把被拖条目移动到目标槽位 */
            fun settleByPointer() {
                val id = draggingId ?: return
                val from = orderedIds.indexOf(id)
                if (from < 0) return
                val center = pointerY - dragGrabOffset + scrollState.value + rowHeight(id) / 2f
                val target = targetIndexFor(center)
                if (target != from) {
                    orderedIds = orderedIds.toMutableList().apply { add(target, removeAt(from)) }
                }
            }

            // 拖到上下边缘自动滚动：以手指在视口内的位置判断
            LaunchedEffect(draggingId) {
                val activeId = draggingId ?: return@LaunchedEffect
                while (true) {
                    withFrameNanos { }
                    if (landing) continue
                    if (viewportHeightPx <= 0) continue
                    val stride = rowHeight(activeId) + spacingPx
                    if (stride <= spacingPx) continue
                    val edge = stride * 0.8f
                    val step = when {
                        pointerY < edge -> -stride / 6f
                        pointerY > viewportHeightPx - edge -> stride / 6f
                        else -> 0f
                    }
                    if (step == 0f) continue
                    val next = (scrollState.value + step).roundToInt()
                        .coerceIn(0, scrollState.maxValue)
                    if (next != scrollState.value) {
                        scrollState.scrollTo(next)
                        settleByPointer()
                    }
                }
            }

            val dragGesture = remember {
                Modifier.pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        // 右侧把手按下立即拖动；其余区域需要长按，避免影响开关点击与列表滚动
                        val start = if (down.position.x >= size.width - handleZonePx) {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            down
                        } else {
                            awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
                        }
                        start.consume()
                        // 手势节点在滚动内容内部：局部坐标本身就是内容坐标，视口坐标要减去滚动偏移
                        val contentY = start.position.y
                        val viewportY = contentY - scrollState.value
                        val tops = slotTops(orderedIds)
                        val hitId = orderedIds.firstOrNull { siteId ->
                            val top = tops[siteId] ?: 0f
                            contentY >= top && contentY < top + rowHeight(siteId)
                        } ?: return@awaitEachGesture
                        landing = false
                        draggingId = hitId
                        // 抓取点相对条目顶部的位置：内容坐标与视口坐标的差值一致，滚动与否都成立
                        dragGrabOffset = contentY - (tops[hitId] ?: 0f)
                        pointerY = viewportY
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            pointerY = change.position.y - scrollState.value
                            settleByPointer()
                            change.consume()
                        }
                        latestOnReorder(orderedIds.map { latestBeanById[it]?.key.orEmpty() })
                        landing = true
                    }
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .onSizeChanged { viewportHeightPx = it.height },
            ) {
                val layoutTops = slotTops(layoutIds)
                val slotTops = slotTops(orderedIds)

                // 松手后先把卡片滑回目标槽位，再交还给列表里的真实条目
                LaunchedEffect(landing) {
                    if (!landing) return@LaunchedEffect
                    val id = draggingId
                    if (id == null) {
                        landing = false
                        return@LaunchedEffect
                    }
                    val targetPointerY = (slotTops[id] ?: 0f) - scrollState.value + dragGrabOffset
                    val from = pointerY
                    animate(0f, 1f, animationSpec = tween(durationMillis = 160)) { fraction, _ ->
                        pointerY = from + (targetPointerY - from) * fraction
                    }
                    // 落位完成后把布局顺序同步成最终顺序：此时各行都在槽位上，直接吸附不会跳
                    draggingId = null
                    layoutIds = orderedIds
                    layoutEpoch++
                    landing = false
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(scrollState)
                        .then(dragGesture)
                        .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    layoutIds.filter { beanById.containsKey(it) }.forEach { id ->
                        val bean = beanById.getValue(id)
                        key(id) {
                            val siteKey = bean.key.orEmpty()
                            val isDragged = draggingId == id
                            // 被拖行也停在目标槽位（只是不可见），松手把显示交还给条目时不会跳位
                            val targetShift = (slotTops[id] ?: 0f) - (layoutTops[id] ?: 0f)
                            val shift = remember { Animatable(0f) }
                            var lastEpoch by remember { mutableStateOf(layoutEpoch) }
                            LaunchedEffect(targetShift, isDragged, layoutEpoch) {
                                if (isDragged || layoutEpoch != lastEpoch) {
                                    lastEpoch = layoutEpoch
                                    shift.snapTo(targetShift)
                                } else {
                                    shift.animateTo(
                                        targetValue = targetShift,
                                        animationSpec = spring(stiffness = Spring.StiffnessLow),
                                    )
                                }
                            }
                            SiteManageRow(
                                title = bean.name?.takeIf { it.isNotEmpty() } ?: siteKey,
                                hidden = siteKey in state.hidden,
                                protected = siteKey in state.protectedSites,
                                dragging = false,
                                modifier = Modifier
                                    .offset { IntOffset(0, shift.value.roundToInt()) }
                                    .alpha(if (isDragged) 0f else 1f),
                                onSizeChanged = { height -> if (height > 0) heights[id] = height },
                                onHiddenChange = { onToggleHidden(siteKey, it) },
                                onProtectedChange = { checked ->
                                    if (checked && !state.hasPassword) {
                                        openPasswordDialog(PasswordDialogMode.Set, pendingKey = siteKey)
                                    } else {
                                        onToggleProtected(siteKey, checked)
                                    }
                                },
                            )
                        }
                    }
                }
                // 被拖卡片画在列表之上：跟手移动且不被滚动容器裁剪，其余卡片按槽位差值做位移动画
                val draggingBean = draggingId?.let { beanById[it] }
                if (draggingBean != null) {
                    val draggingKey = draggingBean.key.orEmpty()
                    SiteManageRow(
                        title = draggingBean.name?.takeIf { it.isNotEmpty() } ?: draggingKey,
                        hidden = draggingKey in state.hidden,
                        protected = draggingKey in state.protectedSites,
                        dragging = true,
                        modifier = Modifier
                            .padding(horizontal = 16.dp)
                            .offset { IntOffset(0, (pointerY - dragGrabOffset).roundToInt()) }
                            .zIndex(2f),
                        onSizeChanged = {},
                        onHiddenChange = {},
                        onProtectedChange = {},
                    )
                }
            }
        }
    }
}

private enum class PasswordDialogMode { Set, Unlock }

/** 为每个站点生成稳定 id：拖动排序时 LazyColumn 依据 id 移动条目，key 重复时补后缀。 */
private fun stableIds(sources: List<SourceBean>): List<String> {
    val used = mutableSetOf<String>()
    return sources.mapIndexed { index, bean ->
        val base = bean.key.orEmpty().ifEmpty { "site@$index" }
        var id = base
        var suffix = 1
        while (!used.add(id)) {
            id = base + "#" + suffix
            suffix++
        }
        id
    }
}

@Composable
private fun SiteManageRow(
    title: String,
    hidden: Boolean,
    protected: Boolean,
    dragging: Boolean,
    onSizeChanged: (Int) -> Unit,
    onHiddenChange: (Boolean) -> Unit,
    onProtectedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                shadowElevation = if (dragging) 16f else 0f
            }
            .onSizeChanged { onSizeChanged(it.height) },
        shape = MaterialTheme.shapes.large,
        color = if (dragging) {
            MaterialTheme.colorScheme.surfaceContainerHigh
        } else {
            MaterialTheme.colorScheme.surfaceBright
        },
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                // 拖动把手：按下即可拖动（手势由列表统一处理，图标只做视觉提示）
                val handleColor = MaterialTheme.colorScheme.onSurfaceVariant
                Canvas(modifier = Modifier.size(20.dp)) {
                    val stroke = 2.dp.toPx()
                    listOf(0.3f, 0.5f, 0.7f).forEach { fy ->
                        drawLine(
                            color = handleColor,
                            start = Offset(size.width * 0.12f, size.height * fy),
                            end = Offset(size.width * 0.88f, size.height * fy),
                            strokeWidth = stroke,
                            cap = StrokeCap.Round,
                        )
                    }
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(Res.string.site_manage_hide),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.width(8.dp))
                    SettingsSwitch(checked = hidden, onCheckedChange = onHiddenChange)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(Res.string.site_manage_protected),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.width(8.dp))
                    SettingsSwitch(checked = protected, onCheckedChange = onProtectedChange)
                }
            }
        }
    }
}

@Composable
private fun InlinePasswordEditor(
    mode: PasswordDialogMode,
    canClear: Boolean,
    onCancel: () -> Unit,
    onConfirmClear: () -> Unit,
    onConfirmSet: (String) -> Unit,
    /** 返回 true 表示密码正确、编辑器可以收起。 */
    onConfirmUnlock: (String) -> Boolean,
) {
    var text by remember(mode) { mutableStateOf("") }
    var wrong by remember(mode) { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        OutlinedTextField(
            value = text,
            onValueChange = {
                text = it
                wrong = false
            },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text(stringResource(Res.string.site_manage_password_title)) },
            visualTransformation = PasswordVisualTransformation(),
        )
        if (wrong) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = stringResource(Res.string.site_manage_password_wrong),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            if (canClear) {
                TextButton(onClick = onConfirmClear) {
                    Text(
                        text = stringResource(Res.string.site_manage_password_clear),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
            TextButton(onClick = onCancel) { Text(stringResource(Res.string.common_cancel)) }
            TextButton(
                enabled = text.isNotBlank(),
                onClick = {
                    val value = text.trim()
                    when (mode) {
                        PasswordDialogMode.Set -> onConfirmSet(value)
                        PasswordDialogMode.Unlock -> if (!onConfirmUnlock(value)) wrong = true
                    }
                },
            ) { Text(stringResource(Res.string.common_confirm)) }
        }
    }
}
