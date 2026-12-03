package com.github.avbox.osc.ui.platform

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable

// 桌面端没有壁纸取色的概念，交给 material-kolor 用固定种子色生成
@Composable
actual fun platformDynamicColorScheme(dark: Boolean): ColorScheme? = null

// 桌面窗口没有系统状态栏，图标明暗无需处理
@Composable
actual fun PlatformSystemBarsEffect(isDark: Boolean) {
}
