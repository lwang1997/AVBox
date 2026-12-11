package com.github.avbox.desktop.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * WebView 兜底嗅探的两块纯逻辑：从整页 HTML 抽地址的正则，以及候选地址的挑选规则。
 *
 * 这两处的错都是「静默」的——正则漏了就返回 null，页面上什么都没发生，
 * 表现为「某些站点点了播放没反应」，没有日志也看不出是哪一层丢的。
 */
class DesktopWebSnifferTest {

    private fun regexHits(html: String) = DesktopWebSniffer.MEDIA_REGEX.findAll(html).map { it.value }.toList()

    // ---- HTML 正则 ----

    @Test
    fun matchesVideoSourceUrl() {
        val html = """<video id="p" src="https://cdn.example.com/v/abc/index.m3u8"></video>"""
        assertEquals(listOf("https://cdn.example.com/v/abc/index.m3u8"), regexHits(html))
    }

    @Test
    fun keepsQueryString() {
        val html = """<source src="https://cdn.example.com/a/index.m3u8?sign=abc&t=1730000000">"""
        assertEquals(listOf("https://cdn.example.com/a/index.m3u8?sign=abc&t=1730000000"), regexHits(html))
    }

    @Test
    fun stopsAtClosingQuoteOrAngleBracket() {
        val html = """var u = 'https://cdn.example.com/a/index.m3u8';<br>"""
        assertEquals(listOf("https://cdn.example.com/a/index.m3u8"), regexHits(html))
    }

    @Test
    fun matchesFlvAndMkvAndIgnoresCase() {
        val html = "https://a.example.com/1.FLV https://b.example.com/2.mkv https://c.example.com/3.M3U8"
        assertEquals(
            listOf("https://a.example.com/1.FLV", "https://b.example.com/2.mkv", "https://c.example.com/3.M3U8"),
            regexHits(html),
        )
    }

    @Test
    fun ignoresNonMediaUrls() {
        val html = "https://a.example.com/poster.jpg https://a.example.com/style.css /local/a.m3u8"
        assertTrue(regexHits(html).isEmpty(), "只认绝对地址且带媒体后缀，实际=" + regexHits(html))
    }

    @Test
    fun escapedSlashUrlsAreNotMatchedByRegex() {
        // JS 变量里的 `https:\/\/…` 是转义形式，正则要求字面 `https://`，所以这里必然抽不到；
        // 那条路走 JS_COLLECT 拿原始串，再由 selectMedia 归一化。两边口径必须都钉住。
        val html = """var url = "https:\/\/cdn.example.com\/a\/index.m3u8";"""
        assertTrue(regexHits(html).isEmpty())
        assertEquals("https://cdn.example.com/a/index.m3u8", DesktopWebSniffer.selectMedia(listOf("""https:\/\/cdn.example.com\/a\/index.m3u8""")))
    }

    // ---- 候选挑选 ----

    @Test
    fun prefersM3u8OverEarlierMp4() {
        val picked = DesktopWebSniffer.selectMedia(
            listOf("https://cdn.example.com/a.mp4", "https://cdn.example.com/a.m3u8"),
        )
        assertEquals("https://cdn.example.com/a.m3u8", picked)
    }

    @Test
    fun fallsBackToMp4WhenNoM3u8() {
        assertEquals(
            "https://cdn.example.com/a.mp4",
            DesktopWebSniffer.selectMedia(listOf("https://cdn.example.com/a.mp4")),
        )
    }

    @Test
    fun dropsAdsTrailersAndSamples() {
        val picked = DesktopWebSniffer.selectMedia(
            listOf(
                "https://cdn.example.com/advert.m3u8",
                "https://cdn.example.com/trailer.m3u8",
                "https://cdn.example.com/sample.mp4",
                "https://cdn.example.com/main.m3u8",
            ),
        )
        assertEquals("https://cdn.example.com/main.m3u8", picked)
    }

    @Test
    fun dropsNonHttpAndTrims() {
        val picked = DesktopWebSniffer.selectMedia(
            listOf("  blob:https://cdn.example.com/a.m3u8  ", "//cdn.example.com/b.m3u8", " https://cdn.example.com/c.m3u8 "),
        )
        assertEquals("https://cdn.example.com/c.m3u8", picked)
    }

    @Test
    fun duplicateUrlsCollapse() {
        assertEquals(
            "https://cdn.example.com/a.m3u8",
            DesktopWebSniffer.selectMedia(
                listOf("https://cdn.example.com/a.m3u8", "https://cdn.example.com/a.m3u8"),
            ),
        )
    }

    @Test
    fun returnsNullWhenNothingUsable() {
        assertNull(DesktopWebSniffer.selectMedia(emptyList()))
        assertNull(DesktopWebSniffer.selectMedia(listOf("https://cdn.example.com/a.ts", "https://cdn.example.com/advert.m3u8")))
    }
}
