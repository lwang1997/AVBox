package com.github.avbox.osc.ui.platform

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context

actual object PlatformClipboard {
    private fun manager(): ClipboardManager? {
        val context = AndroidUiContext.app() ?: return null
        return context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    }

    actual fun copy(text: String) {
        manager()?.setPrimaryClip(ClipData.newPlainText("AVBox", text))
    }

    actual fun paste(): String? {
        val clip = manager()?.primaryClip ?: return null
        if (clip.itemCount == 0) return null
        return clip.getItemAt(0).coerceToText(AndroidUiContext.app())?.toString()
    }
}
