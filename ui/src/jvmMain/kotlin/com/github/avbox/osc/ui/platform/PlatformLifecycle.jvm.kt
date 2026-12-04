package com.github.avbox.osc.ui.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner

@Composable
actual fun PlatformStartedEffect(key: Any?, block: suspend () -> Unit) {
    LaunchedEffect(key) { block() }
}

@Composable
actual fun PlatformPageLifecycleOwner(maxState: Lifecycle.State): LifecycleOwner =
    LocalLifecycleOwner.current
