package com.github.avbox.desktop

/**
 * 窗口级操作接缝。
 *
 * 播放页需要真正的全屏（隐藏标题栏 + 覆盖任务栏），而 Compose 的 `WindowState.placement`
 * 只存在于 Main 的组合根里，子页面拿不到。这里由 Main 在启动时把闭包注册进来，
 * 播放页通过它切全屏；未注册时播放页退回 AWT 的 `GraphicsDevice.fullScreenWindow` 方案。
 */
object DesktopWindowHost {

    /**
     * 当前是否处于全屏。
     *
     * 不靠 `WindowState.placement` 反推：切到 Fullscreen 之后 placement 会被系统/组合层改写，
     * 第二次切换时读回来已经是别的值，导致「越切越进全屏」。这里用显式状态位。
     */
    var fullscreenActive: Boolean = false

    /** 切换全屏，返回切换后的状态（true = 已全屏）。 */
    var toggleFullscreen: (() -> Boolean)? = null

    /** 强制退出全屏（离开播放页时调用，避免把全屏状态带回列表页）。 */
    var exitFullscreen: (() -> Unit)? = null

    /** 查询当前是否全屏。 */
    var isFullscreen: () -> Boolean = { fullscreenActive }
}
