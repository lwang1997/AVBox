package com.github.avbox.osc.ui.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState

@Composable
actual fun PlatformBackHandler(enabled: Boolean, onBack: () -> Unit) {
    val dispatcher = LocalPlatformBackDispatcher.current
    val currentOnBack by rememberUpdatedState(onBack)
    val handler = remember { { currentOnBack() } }
    DisposableEffect(dispatcher, enabled) {
        if (enabled) dispatcher.push(handler)
        onDispose { dispatcher.remove(handler) }
    }
}
