package com.github.avbox.osc.ui.platform

import androidx.compose.ui.Modifier

/** 手机端没有鼠标副键：保持长按弹菜单的原有行为。 */
actual fun Modifier.onSecondaryClick(action: () -> Unit): Modifier = this
