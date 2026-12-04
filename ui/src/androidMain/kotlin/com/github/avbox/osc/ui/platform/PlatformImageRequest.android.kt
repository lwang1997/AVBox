package com.github.avbox.osc.ui.platform

import androidx.compose.ui.text.PlatformTextStyle
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.request.transitionFactory
import coil3.transition.Transition

actual fun ImageRequest.Builder.platformCrossfade(enabled: Boolean): ImageRequest.Builder =
    if (enabled) crossfade(true) else transitionFactory(Transition.Factory.NONE)

actual fun platformTextStyleNoFontPadding(): PlatformTextStyle? =
    PlatformTextStyle(includeFontPadding = false)
