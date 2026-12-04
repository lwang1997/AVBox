package com.github.avbox.osc.ui.platform

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.runtime.Composable

// 桌面窗口没有系统栏遮罩，边距由窗口壳自己留
@Composable
actual fun statusBarInsetsIgnoringVisibility(): WindowInsets = WindowInsets(0, 0, 0, 0)

@Composable
actual fun navigationBarInsetsIgnoringVisibility(): WindowInsets = WindowInsets(0, 0, 0, 0)

// 桌面窗口没有软键盘：输入法相关逻辑走"未显示"分支
@Composable
actual fun isImeVisibleNow(): Boolean = false

actual fun systemUptimeMillis(): Long = System.nanoTime() / 1_000_000L
