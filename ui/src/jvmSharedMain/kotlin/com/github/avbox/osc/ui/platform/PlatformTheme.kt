package com.github.avbox.osc.ui.platform

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable

/**
 * 主题相关的平台能力。
 *
 * - [platformDynamicColorScheme]：Android 12+ 的壁纸取色（Material You）；桌面端没有这个概念，返回 null。
 * - [PlatformSystemBarsEffect]：状态栏/导航栏图标明暗与透明背景。桌面窗口没有系统栏，actual 为空实现。
 */
@Composable
expect fun platformDynamicColorScheme(dark: Boolean): ColorScheme?

@Composable
expect fun PlatformSystemBarsEffect(isDark: Boolean)
