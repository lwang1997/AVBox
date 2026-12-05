package com.github.avbox.osc.ui.platform

import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 详情页顶部动作条需要向下让开的高度。
 *
 * 桌面端自绘标题栏时，窗口的最小化/最大化/关闭按钮覆盖在内容顶部；详情页动作条若仍贴在
 * 窗口顶部就会和这些按钮重叠。由宿主（DesktopWindowFrame）在沉浸标题栏时提供 36dp，
 * 手机端保持 0。只影响 Hero 顶部那一行，不影响全屏背幕。
 */
val LocalDetailTopBarInset = compositionLocalOf<Dp> { 0.dp }
