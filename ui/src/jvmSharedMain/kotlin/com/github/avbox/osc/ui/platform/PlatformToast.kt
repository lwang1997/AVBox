package com.github.avbox.osc.ui.platform

/**
 * 轻提示接缝。
 *
 * Android 侧落到 [android.widget.Toast]；桌面侧没有系统 Toast，先进本地队列，
 * 由壳层（DesktopWindow）轮询 [drain] 用自绘 Snackbar 呈现，未装壳时退化为 stdout。
 */
expect object PlatformToast {
    fun show(text: CharSequence)
    fun show(text: CharSequence, long: Boolean)
    fun drain(): List<String>
}
