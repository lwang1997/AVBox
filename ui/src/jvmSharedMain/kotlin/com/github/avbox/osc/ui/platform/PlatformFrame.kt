package com.github.avbox.osc.ui.platform

/**
 * 等待下一帧。
 *
 * Android 走 `kotlinx-coroutines-android` 的 `awaitFrame`（与 Choreographer 对齐）；
 * 桌面端没有 Choreographer，用 Compose 的 `withFrameNanos`。
 */
expect suspend fun awaitPlatformFrame()

/** 当前线程是否是 UI 主线程（桌面端 Swing EDT 与 Compose 主线程一致） */
expect fun isUiThread(): Boolean
