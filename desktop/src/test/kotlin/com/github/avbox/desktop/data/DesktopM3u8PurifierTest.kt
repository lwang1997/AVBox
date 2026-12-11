package com.github.avbox.desktop.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * 桌面端 m3u8 净化的纯函数部分（不联网）。
 *
 * 主清单选档错了的表现是「明明 4K 源却播 360p」，相对地址解析错了的表现是
 * 「拉不到变体 → 净化失败 → 回落原始地址 → 广告又回来了」。都是静默错误，只能靠测试钉。
 */
class DesktopM3u8PurifierTest {

    private val masterUrl = "https://cdn.example.com/live/show/master.m3u8"

    private fun master(vararg variants: Pair<String, String>): String = buildString {
        appendLine("#EXTM3U")
        appendLine("#EXT-X-VERSION:3")
        variants.forEach { (attrs, uri) ->
            appendLine("#EXT-X-STREAM-INF:$attrs")
            appendLine(uri)
        }
    }

    // ---- pickBestVariant ----

    @Test
    fun picksLargestResolution() {
        val content = master(
            "BANDWIDTH=800000,RESOLUTION=640x360" to "360/index.m3u8",
            "BANDWIDTH=5000000,RESOLUTION=1280x720" to "720/index.m3u8",
            "BANDWIDTH=2000000,RESOLUTION=1920x1080" to "1080/index.m3u8",
        )
        assertEquals(
            "https://cdn.example.com/live/show/1080/index.m3u8",
            DesktopM3u8Purifier.pickBestVariant(masterUrl, content),
        )
    }

    /** 同分辨率（面积相等）时用码率决胜，且 AVERAGE-BANDWIDTH 优先于 BANDWIDTH。 */
    @Test
    fun breaksTieByBandwidth() {
        val content = master(
            "BANDWIDTH=9000000,AVERAGE-BANDWIDTH=2000000,RESOLUTION=1920x1080" to "a.m3u8",
            "BANDWIDTH=6000000,AVERAGE-BANDWIDTH=5000000,RESOLUTION=1920x1080" to "b.m3u8",
        )
        assertEquals("https://cdn.example.com/live/show/b.m3u8", DesktopM3u8Purifier.pickBestVariant(masterUrl, content))
    }

    @Test
    fun keepsAbsoluteVariantUrl() {
        val content = master(
            "BANDWIDTH=1000000,RESOLUTION=1280x720" to "https://other.example.net/720.m3u8",
        )
        assertEquals("https://other.example.net/720.m3u8", DesktopM3u8Purifier.pickBestVariant(masterUrl, content))
    }

    @Test
    fun handlesCrlfAndComments() {
        val content = "#EXTM3U\r\n#EXT-X-STREAM-INF:BANDWIDTH=1,RESOLUTION=1280x720\r\n#EXT-X-MEDIA-SEQUENCE:0\r\nv.m3u8\r\n"
        assertEquals("https://cdn.example.com/live/show/v.m3u8", DesktopM3u8Purifier.pickBestVariant(masterUrl, content))
    }

    @Test
    fun returnsNullWithoutStreamInf() {
        assertNull(DesktopM3u8Purifier.pickBestVariant(masterUrl, "#EXTM3U\n#EXTINF:10,\nseg1.ts\n"))
    }

    /** 只有 STREAM-INF 没有地址行（I-frame 清单等异常主清单）不能崩，返回 null 即可。 */
    @Test
    fun returnsNullWhenVariantHasNoUri() {
        assertNull(
            DesktopM3u8Purifier.pickBestVariant(
                masterUrl,
                "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1,RESOLUTION=1920x1080\n",
            ),
        )
    }

    // ---- resolve ----

    @Test
    fun resolvesRelativeAgainstMaster() {
        assertEquals(
            "https://cdn.example.com/live/show/720/index.m3u8",
            DesktopM3u8Purifier.resolve(masterUrl, "720/index.m3u8"),
        )
    }

    @Test
    fun resolvesRootRelative() {
        assertEquals(
            "https://cdn.example.com/other/x.m3u8",
            DesktopM3u8Purifier.resolve(masterUrl, "/other/x.m3u8"),
        )
    }

    @Test
    fun keepsAbsoluteRef() {
        assertEquals(
            "http://cdn2.example.com/a.m3u8",
            DesktopM3u8Purifier.resolve(masterUrl, "http://cdn2.example.com/a.m3u8"),
        )
    }

    @Test
    fun fallsBackToRawRefOnUnparsableBase() {
        assertEquals("not a url", DesktopM3u8Purifier.resolve(":::", "not a url"))
    }
}
