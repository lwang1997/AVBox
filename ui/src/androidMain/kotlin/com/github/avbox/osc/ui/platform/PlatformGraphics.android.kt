package com.github.avbox.osc.ui.platform

import android.graphics.Bitmap
import android.os.Build
import coil3.Image
import coil3.toBitmap

actual object PlatformGraphics {
    actual fun isBlurSupported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    actual fun isLensSupported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    actual fun imageSamplePixels(image: Image, maxSize: Int): IntArray {
        val raw = try {
            image.toBitmap()
        } catch (e: Throwable) {
            return IntArray(0)
        }
        val source = if (raw.config == Bitmap.Config.HARDWARE) {
            raw.copy(Bitmap.Config.ARGB_8888, false) ?: return IntArray(0)
        } else {
            raw
        }
        val scale = maxSize.toFloat() / maxOf(source.width, source.height, 1)
        val width = (source.width * scale).toInt().coerceIn(1, maxSize)
        val height = (source.height * scale).toInt().coerceIn(1, maxSize)
        val scaled = if (source.width <= maxSize && source.height <= maxSize) {
            source
        } else {
            Bitmap.createScaledBitmap(source, width, height, false)
        }
        val pixels = IntArray(scaled.width * scaled.height)
        scaled.getPixels(pixels, 0, scaled.width, 0, 0, scaled.width, scaled.height)
        return pixels
    }
}
