package com.github.avbox.osc.ui.platform

import android.content.res.Configuration

actual fun platformSmallestWidthDp(): Int {
    val context = AndroidUiContext.app() ?: return 360
    val config: Configuration = context.resources.configuration
    val smallest = config.smallestScreenWidthDp
    return if (smallest > 0) smallest else 360
}
