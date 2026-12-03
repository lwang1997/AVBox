package com.github.avbox.osc.ui.platform

actual object PlatformToast {
    private const val MAX_PENDING = 32
    private val pending = ArrayDeque<String>()

    actual fun show(text: CharSequence) = show(text, false)

    actual fun show(text: CharSequence, long: Boolean) {
        if (pending.size >= MAX_PENDING) pending.removeFirst()
        pending.addLast(text.toString())
        // 桌面壳未消费时至少能在控制台看到（打包成 exe 后写 $HOME/.avbox/log 由 DesktopLogger 接管）
        println("[toast] $text")
    }

    actual fun drain(): List<String> {
        if (pending.isEmpty()) return emptyList()
        val out = pending.toList()
        pending.clear()
        return out
    }
}
