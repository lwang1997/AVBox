package com.github.avbox.osc.ui.platform

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo

@Composable
actual fun screenWidthDp(): Int {
    val size = LocalWindowInfo.current.containerSize
    val density = LocalDensity.current
    return with(density) { size.width.toDp().value }.toInt()
}

@Composable
actual fun screenHeightDp(): Int {
    val size = LocalWindowInfo.current.containerSize
    val density = LocalDensity.current
    return with(density) { size.height.toDp().value }.toInt()
}

@Composable
actual fun screenOrientationLandscape(): Boolean = screenWidthDp() > screenHeightDp()

@Composable
actual fun smallestScreenWidthDp(): Int = minOf(screenWidthDp(), screenHeightDp())

actual fun playerSheetEndMaxWidth(): Float = 560f
