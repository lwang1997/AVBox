package com.github.avbox.shared.core

import java.util.concurrent.atomic.AtomicLong

/**
 * 主线程投递的跨平台抽象，替代 `android.os.Handler(Looper.getMainLooper())`。
 *
 * 平台侧在启动时 `install(...)` 一个 [Poster]：
 * - Android：`Handler(Looper.getMainLooper())`
 * - Desktop：`SwingUtilities.invokeLater` + `javax.swing.Timer`
 *
 * 未安装时（单测、纯 JVM 解析场景）退化为**同步立即执行**，保证不静默丢任务。
 */
object MainThread {

    interface Poster {
        fun post(block: Runnable)

        /** 延迟投递，返回可用于 [cancel] 的 token。 */
        fun schedule(delayMs: Long, block: Runnable): Long

        fun cancel(token: Long)

        fun isMain(): Boolean
    }

    @Volatile
    private var poster: Poster? = null

    private val nextToken = AtomicLong(1L)

    fun install(p: Poster) {
        poster = p
    }

    fun isInstalled(): Boolean = poster != null

    fun isMain(): Boolean = poster?.isMain() ?: true

    fun post(block: () -> Unit) {
        val p = poster
        if (p != null) p.post(Runnable(block)) else block()
    }

    /** 返回可用于 [cancel] 的 token；未安装实现时同步执行并返回 0。 */
    fun schedule(delayMs: Long, block: () -> Unit): Long {
        val p = poster ?: run {
            block()
            return 0L
        }
        val token = nextToken.getAndIncrement()
        p.schedule(delayMs, Runnable(block))
        return token
    }

    fun cancel(token: Long) {
        if (token != 0L) poster?.cancel(token)
    }
}
