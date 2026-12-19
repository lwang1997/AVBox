package com.github.avbox.desktop

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer

/**
 * 窗口装饰开关（仅 Windows 生效）。
 *
 * 不要用 Compose 的 `WindowPlacement.Fullscreen`：它在 Windows 上转发到
 * `GraphicsDevice.setFullScreenWindow`（AWT 独占全屏），会切显示模式，
 * 进入/退出都要卡好几秒。这里全部走 Win32：
 * 去掉 WS_CAPTION / WS_THICKFRAME / 系统菜单换成 WS_POPUP，
 * 再用 SetWindowPos + SWP_FRAMECHANGED 铺满屏幕并让系统重算非客户区。
 *
 * 只依赖 jna 核心包（`:desktop` 已有），不引入 jna-platform。
 */
object DesktopFullscreenWin {

    private const val GWL_STYLE = -16

    private const val WS_CAPTION = 0x00C00000
    private const val WS_THICKFRAME = 0x00040000
    private const val WS_SYSMENU = 0x00080000
    private const val WS_MINIMIZEBOX = 0x00020000
    private const val WS_MAXIMIZEBOX = 0x00010000
    private const val WS_POPUP = 0x80000000L

    private const val SWP_NOZORDER = 0x0004
    private const val SWP_NOMOVE = 0x0002
    private const val SWP_NOSIZE = 0x0001
    private const val SWP_FRAMECHANGED = 0x0020
    private const val SWP_SHOWWINDOW = 0x0040

    /**
     * LONG_PTR：x64 上 8 字节。JNA 按 Java 类型映射宽度，`Long` 就是 64 位整数，
     * 直接用即可（本项目只出 x64 包）。
     */
    private interface User32 : Library {
        fun GetWindowLongPtrW(hwnd: Pointer, index: Int): Long
        fun SetWindowLongPtrW(hwnd: Pointer, index: Int, value: Long): Long
        fun SetWindowPos(
            hwnd: Pointer,
            after: Pointer?,
            x: Int,
            y: Int,
            cx: Int,
            cy: Int,
            flags: Int,
        ): Boolean
    }

    private val user32: User32? by lazy {
        runCatching { Native.load("user32", User32::class.java) }.getOrNull()
    }

    private var savedHwnd: Pointer? = null

    private var savedStyle: Long = 0

    /** 进入前的窗口位置/尺寸：AWT 的缓存会被全屏尺寸覆盖，退出时按这份快照直接还原。 */
    private var savedBounds: java.awt.Rectangle? = null

    /**
     * 直接按 AWT 窗口句柄进入真全屏：去掉标题栏 + 铺满 [x],[y] 起点的 [width]×[height]。
     *
     * 句柄由 JNA 直接取，不依赖窗口标题（Compose 窗口标题可能是视频名，切换期还会短暂变化）。
     */
    fun enter(
        window: java.awt.Window,
        width: Int,
        height: Int,
        x: Int = 0,
        y: Int = 0,
    ): Boolean {
        val startedAt = System.currentTimeMillis()
        val hwnd = runCatching { Native.getWindowPointer(window) }.getOrNull() ?: return false
        val before = runCatching { window.bounds }.getOrNull()
        val entered = enterHwnd(hwnd, width, height, x, y)
        if (entered && savedBounds == null) savedBounds = before
        com.github.avbox.osc.util.AppLog.i(
            "echo-desktop fullscreen enter " + (System.currentTimeMillis() - startedAt) + "ms ok=" + entered,
        )
        return entered
    }

    /** 还原指定 AWT 窗口的样式与进入前的尺寸/位置。 */
    fun exit(window: java.awt.Window): Boolean {
        val startedAt = System.currentTimeMillis()
        val hwnd = runCatching { Native.getWindowPointer(window) }.getOrNull() ?: return false
        if (savedHwnd != null && savedHwnd != hwnd) return false
        val exited = exitHwnd()
        com.github.avbox.osc.util.AppLog.i(
            "echo-desktop fullscreen exit " + (System.currentTimeMillis() - startedAt) + "ms ok=" + exited,
        )
        return exited
    }

    /**
     * 去掉标题栏并把窗口铺满 [x],[y] 起点的 [width]×[height]。重复调用安全（只保存第一次的原样式）。
     * 返回是否成功。
     */
    private fun enterHwnd(
        hwnd: Pointer,
        width: Int,
        height: Int,
        x: Int,
        y: Int,
    ): Boolean {
        val api = user32 ?: return false
        return runCatching {
            // 上一个播放窗口已销毁时 savedHwnd 会失效，这里按句柄变化自动丢弃旧样式
            if (savedHwnd != null && savedHwnd != hwnd) {
                savedHwnd = null
                savedBounds = null
            }
            if (savedHwnd == null) {
                savedHwnd = hwnd
                savedStyle = api.GetWindowLongPtrW(hwnd, GWL_STYLE)
            }
            val removeMask = (WS_CAPTION or WS_THICKFRAME or WS_SYSMENU or WS_MINIMIZEBOX or WS_MAXIMIZEBOX)
                .inv().toLong()
            val style = savedStyle and removeMask
            api.SetWindowLongPtrW(hwnd, GWL_STYLE, style or WS_POPUP)
            api.SetWindowPos(
                hwnd, null, x, y, width, height,
                SWP_FRAMECHANGED or SWP_NOZORDER or SWP_SHOWWINDOW,
            )
            true
        }.getOrDefault(false)
    }

    private fun exitHwnd(): Boolean {
        val api = user32 ?: return false
        val hwnd = savedHwnd ?: return false
        val bounds = savedBounds
        return runCatching {
            api.SetWindowLongPtrW(hwnd, GWL_STYLE, savedStyle)
            if (bounds != null) {
                // 按进入前的尺寸/位置还原：全屏期间 AWT 的 bounds 缓存已经变成全屏尺寸，
                // 只靠 Compose 写回旧值可能被当成「没变化」而跳过，这里直接落到底层窗口
                api.SetWindowPos(
                    hwnd, null, bounds.x, bounds.y, bounds.width, bounds.height,
                    SWP_FRAMECHANGED or SWP_NOZORDER or SWP_SHOWWINDOW,
                )
            } else {
                // 关键：一定要带 NOSIZE/NOMOVE。传 0×0 又不带这两个标志会把窗口缩成零尺寸（窗口直接消失）
                api.SetWindowPos(
                    hwnd, null, 0, 0, 0, 0,
                    SWP_FRAMECHANGED or SWP_NOZORDER or SWP_NOMOVE or SWP_NOSIZE or SWP_SHOWWINDOW,
                )
            }
            savedHwnd = null
            savedBounds = null
            true
        }.getOrDefault(false)
    }
}
