package com.github.avbox.osc.ui.platform

import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import coil3.Image
import coil3.toBitmap

actual object PlatformGraphics {
    // Compose Desktop 的模糊走 Skia，不受 Android 版本门限限制
    actual fun isBlurSupported(): Boolean = true

    // 折射（lens）是 Android 13 的 Material You 效果，桌面端不提供
    actual fun isLensSupported(): Boolean = false

    /**
     * 桌面端取样：Coil 的 JVM 实现给的是 Skia Bitmap，转成 Compose ImageBitmap 后按步长
     * 抽点（不重采样、不额外分配整图数组），供 `ImagePalette` 取封面主色。
     */
    actual fun imageSamplePixels(image: Image, maxSize: Int): IntArray {
        val bitmap = try {
            image.toBitmap()
        } catch (t: Throwable) {
            return IntArray(0)
        }
        val source = try {
            bitmap.asComposeImageBitmap()
        } catch (t: Throwable) {
            return IntArray(0)
        }
        val width = source.width
        val height = source.height
        if (width <= 0 || height <= 0) return IntArray(0)
        val pixelMap = source.toPixelMap()
        val stepX = maxOf(1, width / maxSize)
        val stepY = maxOf(1, height / maxSize)
        val pixels = ArrayList<Int>(minOf(width, maxSize) * minOf(height, maxSize))
        var y = 0
        while (y < height) {
            var x = 0
            while (x < width) {
                pixels.add(pixelMap[x, y].toArgb())
                x += stepX
            }
            y += stepY
        }
        return pixels.toIntArray()
    }
}
