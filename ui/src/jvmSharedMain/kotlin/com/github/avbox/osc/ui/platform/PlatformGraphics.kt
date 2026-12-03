package com.github.avbox.osc.ui.platform

import coil3.Image

/**
 * 图形能力接缝。
 *
 * - [isBlurSupported]：Android 12+ 才有 `RenderEffect` 硬件模糊；桌面端始终可用（Skia 软件模糊）。
 * - [isLensSupported]：Android 13+ 才支持折折射（lens）效果。
 * - [imageSamplePixels]：把图片采样成 ARGB 像素数组（行优先，长度 = 实际取样数），
 *   供 [com.github.avbox.osc.ui.components.ImagePalette] 取主色。空数组表示取样失败。
 */
expect object PlatformGraphics {
    fun isBlurSupported(): Boolean
    fun isLensSupported(): Boolean
    fun imageSamplePixels(image: Image, maxSize: Int): IntArray
}
