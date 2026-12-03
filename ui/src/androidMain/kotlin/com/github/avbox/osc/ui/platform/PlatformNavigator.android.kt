package com.github.avbox.osc.ui.platform

import android.content.Intent
import android.net.Uri

actual object PlatformNavigator {
    actual fun openUrl(url: String): Boolean {
        val context = AndroidUiContext.app() ?: return false
        return try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        } catch (e: Exception) {
            false
        }
    }
}
