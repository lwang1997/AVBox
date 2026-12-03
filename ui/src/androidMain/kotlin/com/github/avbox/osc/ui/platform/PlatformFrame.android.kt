package com.github.avbox.osc.ui.platform

import com.github.avbox.shared.core.MainThread
import kotlinx.coroutines.android.awaitFrame

actual suspend fun awaitPlatformFrame() {
    awaitFrame()
}

actual fun isUiThread(): Boolean = MainThread.isMain()
