package com.github.avbox.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.window.WindowDraggableArea
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CropSquare
import androidx.compose.material.icons.filled.FilterNone
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.FrameWindowScope
import com.github.avbox.osc.ui.platform.LocalWindowTopBarInset
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.ptr.IntByReference
import java.awt.Frame
import java.awt.Toolkit
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent

/**
 * 原版 1.4.0 桌面窗口壳（从 exe 反编译复原）：
 * - 无边框窗口 + Win11 DWM 系统圆角，最大化时系统自动切直角
 * - 自绘 36dp 标题栏：左侧 “AVBox-Desktop”，右侧最小化/最大化/关闭（46×36，16dp 图标）
 * - 标题栏可拖动、双击最大化
 */
private val TitleBarHeight = 36.dp
private val TitleBarButtonWidth = 46.dp

/** 原版关闭按钮 hover 色：0xFFC42B1C（Windows 关闭红）。 */
private val CloseHoverColor = Color(0xFFC42B1C)

@Composable
fun FrameWindowScope.DesktopWindowFrame(
    onClose: () -> Unit,
    immersiveTitleBar: Boolean = false,
    // 真全屏（例如直播播放）：连标题栏一起不画，画面从窗口最顶端开始
    hideTitleBar: Boolean = false,
    contentTopInset: Dp = TitleBarHeight,
    content: @Composable () -> Unit,
) {
    val frame = window
    var maximized by remember { mutableStateOf(frame.isMaximized()) }

    DisposableEffect(frame) {
        applyMaximizedBounds(frame)
        applyWindowCorners(frame)
        val listener = object : ComponentAdapter() {
            override fun componentResized(event: ComponentEvent) {
                maximized = frame.isMaximized()
                // 还原/跨屏后 DWM 圆角偶尔丢失，重设一次（幂等）
                applyWindowCorners(frame)
            }
        }
        frame.addComponentListener(listener)
        onDispose { frame.removeComponentListener(listener) }
    }

    val toggleMaximize = {
        frame.extendedState = if (frame.isMaximized()) {
            Frame.NORMAL
        } else {
            Frame.MAXIMIZED_BOTH
        }
    }

    // 窗口本身的圆角交给 DWM（Win11 无边框窗口默认不圆）；这里不再自绘圆角，
    // 否则 Compose 的裁剪半径与系统圆角不一致会在四角露出窗口底色。
    Surface(
        modifier = Modifier.fillMaxSize(),
        shape = RectangleShape,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Box(Modifier.fillMaxSize()) {
            CompositionLocalProvider(
                // 沉浸标题栏时窗口按钮压在内容上：页面顶部动作条让开这一条，避免与 ×/最大化重叠
                LocalWindowTopBarInset provides if (immersiveTitleBar) TitleBarHeight else 0.dp,
            ) {
                Box(Modifier.fillMaxSize().padding(top = contentTopInset)) {
                    content()
                }
            }
            DesktopTitleBar(
                maximized = maximized,
                overlay = immersiveTitleBar,
                visible = !hideTitleBar,
                onToggleMaximize = toggleMaximize,
                onClose = onClose,
            )
        }
    }
}

@Composable
private fun FrameWindowScope.DesktopTitleBar(
    maximized: Boolean,
    overlay: Boolean,
    visible: Boolean,
    onToggleMaximize: () -> Unit,
    onClose: () -> Unit,
) {
    if (!visible) return
    WindowDraggableArea(modifier = Modifier.fillMaxWidth().height(TitleBarHeight)) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .doubleClick(onToggleMaximize),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!overlay) {
                Spacer(Modifier.width(14.dp))
                Text(
                    text = "AVBox-Desktop",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.weight(1f))
            TitleBarButton(
                icon = Icons.Filled.Remove,
                description = "最小化",
                danger = false,
                overlay = overlay,
                onClick = { window.extendedState = window.extendedState or Frame.ICONIFIED },
            )
            TitleBarButton(
                icon = if (maximized) Icons.Filled.FilterNone else Icons.Filled.CropSquare,
                description = if (maximized) "还原" else "最大化",
                danger = false,
                overlay = overlay,
                onClick = onToggleMaximize,
            )
            TitleBarButton(
                icon = Icons.Filled.Close,
                description = "关闭",
                danger = true,
                overlay = overlay,
                onClick = onClose,
            )
        }
    }
}

@Composable
private fun TitleBarButton(
    icon: ImageVector,
    description: String,
    danger: Boolean,
    overlay: Boolean,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val background = when {
        !hovered -> Color.Transparent
        danger -> CloseHoverColor
        overlay -> Color.White.copy(alpha = 0.16f)
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    val tint = when {
        hovered && danger -> Color.White
        overlay -> Color.White
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Box(
        modifier = Modifier
            .size(TitleBarButtonWidth, TitleBarHeight)
            .background(background)
            .clickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = description, modifier = Modifier.size(16.dp), tint = tint)
    }
}

private fun Frame.isMaximized(): Boolean = (extendedState and Frame.MAXIMIZED_BOTH) == Frame.MAXIMIZED_BOTH

private const val DWMWA_WINDOW_CORNER_PREFERENCE = 33
private const val DWMWCP_ROUND = 2

private interface DwmApi : Library {
    fun DwmSetWindowAttribute(hwnd: Pointer, attr: Int, value: IntByReference, size: Int): Int
}

/**
 * Win11 的无边框窗口默认是直角：显式让 DWM 画系统圆角。
 * 最大化时系统会自动使用直角；Win10 上调用失败静默忽略。
 */
private fun applyWindowCorners(frame: Frame) {
    if (!System.getProperty("os.name").orEmpty().startsWith("Windows")) return
    runCatching {
        val hwnd = Native.getWindowPointer(frame) ?: return
        val dwm = Native.load("dwmapi", DwmApi::class.java)
        dwm.DwmSetWindowAttribute(hwnd, DWMWA_WINDOW_CORNER_PREFERENCE, IntByReference(DWMWCP_ROUND), 4)
    }
}

/** 原版窗体外扩 8dp，最大化时按屏幕可用区（扣掉任务栏）限制，避免盖住任务栏。 */
private fun applyMaximizedBounds(frame: Frame) {
    val configuration = frame.graphicsConfiguration ?: return
    val insets = Toolkit.getDefaultToolkit().getScreenInsets(configuration)
    val bounds = configuration.bounds
    frame.maximizedBounds = java.awt.Rectangle(
        bounds.x + insets.left,
        bounds.y + insets.top,
        bounds.width - insets.left - insets.right,
        bounds.height - insets.top - insets.bottom,
    )
}

/** 双击标题栏切换最大化（原版判定：350ms 内、位移小于 8px）。 */
private fun Modifier.doubleClick(onDoubleClick: () -> Unit): Modifier = pointerInput(onDoubleClick) {
    var lastDownAt = 0L
    var lastPosition = Offset.Zero
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (event.type != PointerEventType.Press) continue
            val change = event.changes.firstOrNull() ?: continue
            val now = System.currentTimeMillis()
            val sameSpot = (change.position - lastPosition).getDistance() < 8f
            if (sameSpot && now - lastDownAt in 1..350) {
                onDoubleClick()
                lastDownAt = 0L
            } else {
                lastDownAt = now
                lastPosition = change.position
            }
        }
    }
}
