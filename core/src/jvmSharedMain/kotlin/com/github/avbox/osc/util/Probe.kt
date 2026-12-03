package com.github.avbox.osc.util

import java.util.concurrent.atomic.AtomicInteger

/**
 * 启动/帧级耗时探针（原 `util/Probe.kt` 的跨平台版）。
 *
 * 原实现依赖 `android.os.SystemClock` 与 `android.os.Trace` 以及 app 的 `BuildConfig.DEBUG`；
 * 这里改为：
 * - 时间源换成 `System.nanoTime()`（单调时钟，跨平台一致）；
 * - `Trace` 段落退化为 no-op（Android 侧如需 systrace 可后续加 hook）；
 * - 开关由 [debug] 决定，平台启动时按自身 debug 标记注入。
 */
object Probe {

    @Volatile
    @JvmStatic
    var debug: Boolean = false

    private val frameKvCalls = AtomicInteger()

    private fun nowMs(): Long = System.nanoTime() / 1_000_000L

    @JvmStatic
    fun <T> step(label: String, block: () -> T): T {
        if (!debug) return block()
        val startedAt = nowMs()
        val result = block()
        AppLog.i("echo-boot " + label + " dt=" + (nowMs() - startedAt) + "ms")
        return result
    }

    @JvmStatic
    fun countKvCall() {
        if (!debug) return
        frameKvCalls.incrementAndGet()
    }

    @JvmStatic
    fun measure(owner: Any, label: String, block: () -> Unit) {
        if (!debug) {
            block()
            return
        }
        val startedAt = System.nanoTime()
        val callsBefore = frameKvCalls.get()
        try {
            block()
        } finally {
            val elapsedMs = (System.nanoTime() - startedAt) / 1_000_000.0
            val calls = frameKvCalls.get() - callsBefore
            AppLog.i("echo-frame kv:" + owner.javaClass.simpleName + "." + label + " dt=" + elapsedMs + "ms calls=" + calls)
        }
    }

    @JvmStatic
    fun trace(section: String, block: () -> Unit) {
        call(section, block)
    }

    @JvmStatic
    fun <T> call(section: String, block: () -> T): T {
        if (!debug) return block()
        // 保底实现：仅在 debug 下做一次空段落，便于后续接 systrace / perfetto
        return block()
    }
}
