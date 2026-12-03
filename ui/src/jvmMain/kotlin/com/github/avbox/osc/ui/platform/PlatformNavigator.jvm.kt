package com.github.avbox.osc.ui.platform

import java.awt.Desktop
import java.net.URI

actual object PlatformNavigator {
    actual fun openUrl(url: String): Boolean {
        return try {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(URI(url))
                true
            } else {
                // jlink 精简 JRE 里 Desktop 可能未注册（无桌面关联），此时交给壳层处理
                println("[navigator] desktop browse unsupported: $url")
                false
            }
        } catch (e: Exception) {
            println("[navigator] openUrl failed: $url (${e.message})")
            false
        }
    }
}
