package com.github.avbox.osc.ui.platform

import androidx.compose.runtime.Composable

/**
 * 窗口尺寸接缝。
 *
 * Android 走 `LocalConfiguration`；桌面走 `LocalWindowInfo.containerSize`，
 * 窗口拉伸后会自动重组，版式跟着变。
 */
@Composable
expect fun screenWidthDp(): Int

@Composable
expect fun screenHeightDp(): Int

@Composable
expect fun screenOrientationLandscape(): Boolean

/** 播放器右侧弹层的最大宽度（dp）：手机上限 420，桌面放宽到 560 */
expect fun playerSheetEndMaxWidth(): Float
