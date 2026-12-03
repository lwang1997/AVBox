package com.github.avbox.osc.ui.platform

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.runtime.Composable

// 桌面窗口没有系统栏遮罩，边距由窗口壳自己留
@Composable
actual fun statusBarInsetsIgnoringVisibility(): WindowInsets = WindowInsets(0, 0, 0, 0)

@Composable
actual fun navigationBarInsetsIgnoringVisibility(): WindowInsets = WindowInsets(0, 0, 0, 0)
