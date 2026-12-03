package com.github.avbox.osc.ui.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect

@Composable
actual fun PlatformStartedEffect(key: Any?, block: suspend () -> Unit) {
    LaunchedEffect(key) { block() }
}
