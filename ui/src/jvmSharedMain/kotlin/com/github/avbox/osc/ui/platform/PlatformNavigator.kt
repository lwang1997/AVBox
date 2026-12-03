package com.github.avbox.osc.ui.platform

/**
 * 外部导航接缝：打开系统浏览器 / 外部 App。
 *
 * 应用内 Activity 跳转不在这里（那属于 `:app` 的宿主职责，桌面端用路由表另行实现）。
 */
expect object PlatformNavigator {
    /** @return 是否成功交给系统处理 */
    fun openUrl(url: String): Boolean
}
