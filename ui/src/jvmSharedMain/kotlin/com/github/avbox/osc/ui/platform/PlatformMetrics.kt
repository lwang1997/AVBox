package com.github.avbox.osc.ui.platform

/**
 * 屏幕最小宽度，单位 dp。用于决定"平板/桌面"版式还是"手机"版式。
 *
 * Android：`Configuration.smallestScreenWidthDp`
 * 桌面：窗口短边（dp 与 px 1:1）
 */
expect fun platformSmallestWidthDp(): Int

/** 常见断点：≥ 600dp 视为宽屏（平板 / 桌面窗口） */
const val WIDE_LAYOUT_BREAKPOINT_DP: Int = 600
