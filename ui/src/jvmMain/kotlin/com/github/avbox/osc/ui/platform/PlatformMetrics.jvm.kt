package com.github.avbox.osc.ui.platform

import java.awt.GraphicsEnvironment

actual fun platformSmallestWidthDp(): Int {
    val bounds = try {
        GraphicsEnvironment.getLocalGraphicsEnvironment().maximumWindowBounds
    } catch (e: Throwable) {
        null
    } ?: return 900
    return minOf(bounds.width, bounds.height)
}
