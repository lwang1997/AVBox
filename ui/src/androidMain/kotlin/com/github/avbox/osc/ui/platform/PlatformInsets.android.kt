package com.github.avbox.osc.ui.platform

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.runtime.Composable

@Composable
actual fun statusBarInsetsIgnoringVisibility(): WindowInsets = WindowInsets.statusBarsIgnoringVisibility

@Composable
actual fun navigationBarInsetsIgnoringVisibility(): WindowInsets = WindowInsets.navigationBarsIgnoringVisibility

@Composable
actual fun isImeVisibleNow(): Boolean = WindowInsets.isImeVisible

actual fun systemUptimeMillis(): Long = android.os.SystemClock.elapsedRealtime()
