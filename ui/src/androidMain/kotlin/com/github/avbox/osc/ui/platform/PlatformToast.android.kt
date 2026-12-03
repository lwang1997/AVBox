package com.github.avbox.osc.ui.platform

import android.widget.Toast
import com.github.avbox.shared.core.MainThread

actual object PlatformToast {
    private const val MAX_PENDING = 16
    private val pending = ArrayDeque<String>()

    actual fun show(text: CharSequence) = show(text, false)

    actual fun show(text: CharSequence, long: Boolean) {
        val context = AndroidUiContext.app()
        if (context == null) {
            // Application 还没起来（极早期日志型提示）：先缓存，等 install 后再补显
            if (pending.size >= MAX_PENDING) pending.removeFirst()
            pending.addLast(text.toString())
            return
        }
        val duration = if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT
        val run = Runnable { Toast.makeText(context, text, duration).show() }
        if (MainThread.isMain()) run.run() else MainThread.post { run.run() }
    }

    actual fun drain(): List<String> {
        if (pending.isEmpty()) return emptyList()
        val out = pending.toList()
        pending.clear()
        return out
    }

    internal fun flushPending() {
        if (pending.isEmpty()) return
        val out = drain()
        val context = AndroidUiContext.app() ?: return
        MainThread.post { out.forEach { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() } }
    }
}
