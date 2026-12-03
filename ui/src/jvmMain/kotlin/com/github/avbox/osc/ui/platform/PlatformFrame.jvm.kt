package com.github.avbox.osc.ui.platform

import androidx.compose.runtime.withFrameNanos

actual suspend fun awaitPlatformFrame() {
    withFrameNanos { }
}

actual fun isUiThread(): Boolean = javax.swing.SwingUtilities.isEventDispatchThread()
