package com.github.avbox.desktop

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString

/**
 * 窗口装饰开关（仅 Windows 生效）。
 *
 * Compose 的 `WindowPlacement.Fullscreen` 与 AWT 的 `GraphicsDevice.fullScreenWindow`
 * 在本机实测都只把窗口铺满屏幕，**标题栏仍然保留**（undecorated 只能在构建前设定）。
 * 这里直接改 Win32 窗口样式位：去掉 WS_CAPTION / WS_THICKFRAME / 系统菜单，
 * 换成 WS_POPUP，再用 SWP_FRAMECHANGED 让系统重算非客户区。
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
        fun FindWindowW(className: WString?, windowName: WString?): Pointer?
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

    private fun hwndOf(title: String): Pointer? {
        val api = user32 ?: return null
        return runCatching { api.FindWindowW(null, WString(title)) }.getOrNull()
    }

    /**
     * 去掉标题栏并把窗口铺满 [width]×[height]。重复调用安全（只保存第一次的原样式）。
     * 返回是否成功。
     */
    fun enter(title: String, width: Int, height: Int): Boolean {
        val api = user32 ?: return false
        val hwnd = hwndOf(title) ?: return false
        return runCatching {
            if (savedHwnd == null) {
                savedHwnd = hwnd
                savedStyle = api.GetWindowLongPtrW(hwnd, GWL_STYLE)
            }
            val removeMask = (WS_CAPTION or WS_THICKFRAME or WS_SYSMENU or WS_MINIMIZEBOX or WS_MAXIMIZEBOX)
                .inv().toLong()
            val style = savedStyle and removeMask
            api.SetWindowLongPtrW(hwnd, GWL_STYLE, style or WS_POPUP)
            api.SetWindowPos(
                hwnd, null, 0, 0, width, height,
                SWP_FRAMECHANGED or SWP_NOZORDER or SWP_SHOWWINDOW,
            )
            true
        }.getOrDefault(false)
    }

    /** 还原原始窗口样式。 */
    fun exit(title: String): Boolean {
        val api = user32 ?: return false
        val hwnd = savedHwnd ?: return false
        return runCatching {
            api.SetWindowLongPtrW(hwnd, GWL_STYLE, savedStyle)
            // 关键：一定要带 NOSIZE/NOMOVE。传 0×0 又不带这两个标志会把窗口缩成零尺寸（窗口直接消失）
            api.SetWindowPos(
                hwnd, null, 0, 0, 0, 0,
                SWP_FRAMECHANGED or SWP_NOZORDER or SWP_NOMOVE or SWP_NOSIZE or SWP_SHOWWINDOW,
            )
            savedHwnd = null
            true
        }.getOrDefault(false)
    }
}
