package com.github.avbox.osc.ui.platform

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.runtime.Composable

/**
 * 系统栏 Insets 接缝。
 *
 * `statusBars` / `navigationBars` 在 Compose Multiplatform 的 common 里也有，但它们会随
 * 可见性归零；"IgnoringVisibility" 变体只在 Android 提供，桌面端按 0 处理。
 */
@Composable
expect fun statusBarInsetsIgnoringVisibility(): WindowInsets

@Composable
expect fun navigationBarInsetsIgnoringVisibility(): WindowInsets

/** 输入法是否正在显示（Android 读 IME insets；桌面端没有软键盘，恒 false） */
@Composable
expect fun isImeVisibleNow(): Boolean

/** 单调时钟毫秒（Android SystemClock.elapsedRealtime；桌面 System.nanoTime） */
expect fun systemUptimeMillis(): Long
