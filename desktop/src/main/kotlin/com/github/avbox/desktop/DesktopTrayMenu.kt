package com.github.avbox.desktop

import java.awt.AWTEvent
import java.awt.event.AWTEventListener
import java.awt.Point
import java.awt.Rectangle
import java.awt.Toolkit
import java.awt.event.MouseEvent
import javax.swing.JMenuItem
import javax.swing.JPopupMenu
import javax.swing.JWindow
import javax.swing.SwingUtilities

/**
 * 托盘右键菜单。
 *
 * 不用 `java.awt.PopupMenu`：本机 JBR 21 画 **AWT 原生组件**里的中文时，不管指定哪个字体
 * 都整片变成「口口」空心方块（`Font.canDisplay('显')` 却是 true，字体本身没缺字；
 * 同一进程里 Swing 的 JLabel / JPopupMenu 中文完全正常）。排查记录见 `--selftest-tray`：
 * `Oracle 17` 与 `jbr-17` 渲染正常、`jbr-21` 是方块，与是否 jlink 裁剪无关。
 *
 * 因此菜单改用 Swing 的 [JPopupMenu]，靠一个 1×1 的 [JWindow] 当宿主贴在鼠标位置。
 * 代价是 JPopupMenu 在「没有 invoker 窗口」时不会自动收起，所以自己监听全局鼠标点击。
 */
object DesktopTrayMenu {

    private var host: JWindow? = null
    private var popup: JPopupMenu? = null
    private var dismisser: AWTEventListener? = null

    /** 空字符串表示分隔线。 */
    fun items(vararg entries: Pair<String, () -> Unit>): List<Pair<String, () -> Unit>> = entries.toList()

    fun showAt(screenPoint: Point, entries: List<Pair<String, () -> Unit>>) {
        SwingUtilities.invokeLater { showNow(screenPoint, entries) }
    }

    /** 菜单当前可见区域（屏幕坐标），供 `--selftest-tray` 截图用。 */
    fun visibleBounds(): Rectangle? {
        val menu = popup ?: return null
        if (!menu.isVisible) return null
        val origin = menu.locationOnScreen
        return Rectangle(origin.x, origin.y, menu.width, menu.height)
    }

    fun hide() {
        dismisser?.let { runCatching { Toolkit.getDefaultToolkit().removeAWTEventListener(it) } }
        dismisser = null
        popup?.let { menu -> runCatching { menu.isVisible = false } }
        popup = null
        host?.let { window -> runCatching { window.dispose() } }
        host = null
    }

    private fun showNow(screenPoint: Point, entries: List<Pair<String, () -> Unit>>) {
        hide()
        val menu = JPopupMenu()
        for ((label, action) in entries) {
            if (label.isEmpty()) {
                menu.addSeparator()
            } else {
                menu.add(JMenuItem(label).apply {
                    addActionListener {
                        hide()
                        action()
                    }
                })
            }
        }
        val window = JWindow().apply {
            isAlwaysOnTop = true
            // 不抢焦点：否则弹菜单会把主窗口变灰、标题栏闪一下
            focusableWindowState = false
            setLocation(screenPoint)
            setSize(1, 1)
            isVisible = true
        }
        // 点菜单外面要收起：JPopupMenu 自己只处理 popup 内部的鼠标，外面的点击得自己听。
        // 注意 AWTEventListener 比组件先收到事件，落在菜单里的按下必须放过，否则菜单项点不中。
        val listener = AWTEventListener { event: AWTEvent ->
            if (event is MouseEvent && event.id == MouseEvent.MOUSE_PRESSED) {
                val bounds = visibleBounds()
                val point = event.locationOnScreen
                if (bounds == null || point == null || !bounds.contains(point)) hide()
            }
        }
        Toolkit.getDefaultToolkit().addAWTEventListener(listener, java.awt.AWTEvent.MOUSE_EVENT_MASK)
        host = window
        popup = menu
        dismisser = listener
        menu.show(window.contentPane, 0, 0)
    }
}
