package com.github.avbox.osc.ui.platform

/**
 * 收起输入法端口。Android 实现走 InputMethodManager；桌面端无软键盘，保持默认空实现。
 * app 在启动时注入（与 `PlatformApp.restart` / `DanmuSource.lineApiUrl` 同范式）。
 */
object ImePort {
    var hide: () -> Unit = {}
}

fun hideImeNow() = ImePort.hide()
