package com.github.avbox.desktop

import coil3.ColorImage
import com.github.avbox.osc.ui.components.ImagePalette
import com.github.avbox.osc.ui.platform.PlatformGraphics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 桌面端封面取色的取样链路：Coil Image → Skia Bitmap → 像素数组 → 主色。
 * 这条链路此前是空实现（返回空数组），详情页/首页 Hero 的封面主色永远拿不到。
 */
class DesktopImagePaletteTest {

    @Test
    fun samplePixels_readsUniformColorImage() {
        val color = 0xFF3366CC.toInt()
        val image = ColorImage(color = color, width = 8, height = 8, size = 8L * 8 * 4, shareable = false)
        val pixels = PlatformGraphics.imageSamplePixels(image, 24)
        assertTrue("取样不能为空", pixels.isNotEmpty())
        assertTrue("像素应带 alpha", pixels.all { (it ushr 24) != 0 })
        val r = (pixels[0] shr 16) and 0xFF
        val g = (pixels[0] shr 8) and 0xFF
        val b = pixels[0] and 0xFF
        assertEquals(0x33, r)
        assertEquals(0x66, g)
        assertEquals(0xCC, b)
    }

    @Test
    fun seedOf_colorImageKeepsHue() {
        val seed = ImagePalette.seedOf(
            ColorImage(color = 0xFF3366CC.toInt(), width = 8, height = 8, size = 256L, shareable = false),
        )
        assertTrue("应能取到主色", seed != null)
        val r = (seed!! shr 16) and 0xFF
        val g = (seed shr 8) and 0xFF
        val b = seed and 0xFF
        assertTrue("蓝色通道应为最大分量", b > r && b > g)
    }
}
