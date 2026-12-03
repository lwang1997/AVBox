package com.github.avbox.osc.ui.platform

import android.content.Context

/**
 * `:ui` 的 Android 实现需要一个进程级 Context（Toast / 剪贴板 / 启动外部 Activity）。
 *
 * 由 `:app` 在 `Application.onCreate` 里调用 [install] 注入 ——
 * `:ui` 不能反向依赖 `:app` 的 AppContextHolder。
 */
object AndroidUiContext {
    @Volatile
    private var appContext: Context? = null

    @JvmStatic
    fun install(context: Context) {
        appContext = context.applicationContext
        PlatformToast.flushPending()
    }

    @JvmStatic
    fun app(): Context? = appContext
}
