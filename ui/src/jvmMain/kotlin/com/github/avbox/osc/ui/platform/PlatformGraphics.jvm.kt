package com.github.avbox.osc.ui.platform

import coil3.Image

actual object PlatformGraphics {
    // Compose Desktop 的模糊走 Skia，不受 Android 版本门限限制
    actual fun isBlurSupported(): Boolean = true

    // 折射（lens）是 Android 13 的 Material You 效果，桌面端不提供
    actual fun isLensSupported(): Boolean = false

    // 桌面端取主色的取样器依赖 Skiko 位图，随 T5 的图片链路一起接入；
    // 未接入时返回空数组，调用方会退回默认配色（不崩、不阻塞渲染）。
    actual fun imageSamplePixels(image: Image, maxSize: Int): IntArray = IntArray(0)
}
