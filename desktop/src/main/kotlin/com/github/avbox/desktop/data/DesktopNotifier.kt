package com.github.avbox.desktop.data

import java.awt.TrayIcon

/**
 * 桌面通知出口：统一走系统托盘气泡。
 *
 * 托盘创建晚于启动检查时，先缓存最后一条消息，托盘就绪后补发。
 */
object DesktopNotifier {

    @Volatile
    private var tray: TrayIcon? = null

    @Volatile
    private var pending: Pair<String, String>? = null

    fun attach(icon: TrayIcon?) {
        tray = icon
        val queued = pending
        if (icon != null && queued != null) {
            pending = null
            runCatching {
                icon.displayMessage(queued.first, queued.second, TrayIcon.MessageType.INFO)
            }
        }
    }

    fun notify(title: String, text: String) {
        val icon = tray
        if (icon == null) {
            pending = title to text
            return
        }
        runCatching { icon.displayMessage(title, text, TrayIcon.MessageType.INFO) }
    }
}
