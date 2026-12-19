package com.github.avbox.desktop

import com.github.avbox.osc.util.AppLog
import java.awt.Component
import java.awt.Container
import java.awt.Window
import org.jetbrains.skiko.SkiaLayer
import org.jetbrains.skiko.SkikoProperties

/**
 * 首帧渲染参数的一次性快照。
 *
 * Compose Desktop 的实际渲染后端由 skiko 按系统能力协商，未必等于请求值：
 * 请求 D3D 却回落到软件渲染、vsync 不可用、window alpha 不是 255、多帧缓冲，
 * 都会表现为「窗口能出但播放画面黑 / 撕裂 / 一帧延迟」，而日志里一个字都没有。
 * 这里只在窗口建立后打一次（不重复刷屏），用来先把环境事实钉住。
 */
internal object DesktopRenderDiagnostics {

    private const val TAG = "DesktopRender"

    private var logged = false

    fun logOnce(window: Window) {
        if (logged) return
        logged = true
        runCatching {
            val layer = findLayer(window)
            AppLog.i(
                "echo-desktop-render: actual=" + (layer?.renderApi?.name ?: "unknown") +
                    " requested=" + SkikoProperties.renderApi.name +
                    " vsync=" + SkikoProperties.vsyncEnabled +
                    " windowAlpha=" + (window.background?.alpha ?: 255) +
                    " frameBuffering=" + SkikoProperties.frameBuffering.name,
            )
        }.onFailure { AppLog.e(TAG, it) }
    }

    private fun findLayer(root: Component): SkiaLayer? {
        if (root is SkiaLayer) return root
        val container = root as? Container ?: return null
        for (child in container.components) findLayer(child)?.let { return it }
        return null
    }

    private val watchdogStarted = java.util.concurrent.atomic.AtomicBoolean(false)

    /**
     * UI 线程卡顿探针：周期性往 EDT 投递一个空任务，量它排队了多久才执行。
     *
     * 「点播放/全屏/退全屏卡几秒」到底是 EDT 被堵，还是渲染线程/网络慢，日志里必须能区分：
     * 只有 EDT 排队时间会在这里出现。超过 [thresholdMs] 打一条（2 秒冷却，避免刷屏）。
     */
    fun startEdtWatchdog(thresholdMs: Long = 300L) {
        if (!watchdogStarted.compareAndSet(false, true)) return
        Thread({
            var lastLogAt = 0L
            while (true) {
                try {
                    Thread.sleep(120L)
                    val postedAt = System.currentTimeMillis()
                    val done = java.util.concurrent.atomic.AtomicBoolean(false)
                    javax.swing.SwingUtilities.invokeLater { done.set(true) }
                    // 排队期间每 250ms 采一次 EDT 栈：卡住时能直接看到它卡在哪个函数
                    var samples = 0
                    while (!done.get() && samples < 6) {
                        Thread.sleep(250L)
                        if (done.get()) break
                        samples++
                        dumpEventQueueStack(samples * 250L)
                    }
                    val lag = System.currentTimeMillis() - postedAt
                    if (lag >= thresholdMs && System.currentTimeMillis() - lastLogAt > 2_000L) {
                        lastLogAt = System.currentTimeMillis()
                        AppLog.i("echo-desktop edt stall " + lag + "ms")
                    }
                } catch (th: Throwable) {
                    // 探针本身不能影响主流程
                }
            }
        }, "edt-watchdog").apply { isDaemon = true }.start()
    }

    /** 打印 AWT-EventQueue 线程当前栈（只取最上面几帧，避免刷屏）。 */
    private fun dumpEventQueueStack(busyMs: Long) {
        runCatching {
            val edt = Thread.getAllStackTraces().entries
                .firstOrNull { it.key.name.startsWith("AWT-EventQueue") } ?: return
            val frames = edt.value.take(12).joinToString(" | ") { it.toString().substringAfter("at ") }
            AppLog.i("echo-desktop edt busy " + busyMs + "ms @ " + frames)
        }
    }
}
