package com.github.avbox.osc.ui.platform

import androidx.compose.ui.text.PlatformTextStyle
import coil3.request.ImageRequest
import coil3.request.ErrorResult
import coil3.request.SuccessResult
import coil3.request.crossfade
import coil3.request.transitionFactory
import coil3.transition.Transition

actual fun ImageRequest.Builder.platformCrossfade(enabled: Boolean): ImageRequest.Builder =
    if (enabled) crossfade(true) else transitionFactory(Transition.Factory.NONE)

actual fun platformTextStyleNoFontPadding(): PlatformTextStyle? =
    PlatformTextStyle(includeFontPadding = false)

actual fun platformPreloadImage(url: String, onResult: ((Boolean) -> Unit)?) {
    val context = AndroidUiContext.app()
    if (context == null) {
        onResult?.invoke(false)
        return
    }
    val request = ImageRequest.Builder(context)
        .data(url)
        .listener(object : ImageRequest.Listener {
            override fun onSuccess(request: ImageRequest, result: SuccessResult) {
                onResult?.invoke(true)
            }

            override fun onError(request: ImageRequest, result: ErrorResult) {
                onResult?.invoke(false)
            }
        })
        .build()
    coil3.SingletonImageLoader.get(context).enqueue(request)
}
