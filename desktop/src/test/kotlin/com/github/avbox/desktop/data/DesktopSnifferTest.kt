package com.github.avbox.desktop.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 桌面端嗅探的纯函数部分（不启动浏览器、不联网）。
 *
 * 这几条判定决定「要不要去嗅探」「嗅探出来的是不是真 HLS」，
 * 判错的表现分别是白等 30 秒 / 拿错 extractor 黑屏，所以要用测试钉住。
 */
class DesktopSnifferTest {

    // ---- DesktopHtmlSniffer.absoluteOf ----

    @Test
    fun absoluteKeepsFullUrl() {
        assertEquals(
            "https://cdn.example.com/v/1.m3u8",
            DesktopHtmlSniffer.absoluteOf("https://cdn.example.com/v/1.m3u8", "https://site.example.com/play/1"),
        )
    }

    @Test
    fun absoluteRestoresProtocolRelativeUrl() {
        assertEquals(
            "https://cdn.example.com/v/1.m3u8",
            DesktopHtmlSniffer.absoluteOf("//cdn.example.com/v/1.m3u8", "https://site.example.com/play/1"),
        )
    }

    @Test
    fun absoluteResolvesRootRelativePath() {
        assertEquals(
            "https://site.example.com/v/1.m3u8",
            DesktopHtmlSniffer.absoluteOf("/v/1.m3u8", "https://site.example.com/play/1"),
        )
    }

    // ---- DesktopHtmlSniffer.find ----

    @Test
    fun findPicksHlsUrlVariable() {
        val html = """<script>var player = { hls_url: "https://cdn.example.com/v/1.m3u8" };</script>"""
        assertEquals(
            "https://cdn.example.com/v/1.m3u8",
            DesktopHtmlSniffer.find(html, "https://site.example.com/play/1"),
        )
    }

    @Test
    fun findUnescapesJsonSlashes() {
        // 页面里给的常是 "https:\/\/cdn...\/1.m3u8"，不还原就拼不出可用地址
        val html = """<script>config = {"url":"https:\/\/cdn.example.com\/v\/1.m3u8"}</script>"""
        assertEquals(
            "https://cdn.example.com/v/1.m3u8",
            DesktopHtmlSniffer.find(html, "https://site.example.com/play/1"),
        )
    }

    @Test
    fun findPrefersM3u8OverMp4() {
        val html = """
            <script>
            var a = "https://cdn.example.com/v/ep1.mp4";
            var b = "https://cdn.example.com/v/ep1.m3u8";
            </script>
        """.trimIndent()
        assertEquals(
            "https://cdn.example.com/v/ep1.m3u8",
            DesktopHtmlSniffer.find(html, "https://site.example.com/play/1"),
        )
    }

    @Test
    fun findIgnoresImageAssets() {
        val html = """<script>var cover = "https://cdn.example.com/img/poster.jpg";</script>"""
        assertNull(DesktopHtmlSniffer.find(html, "https://site.example.com/play/1"))
    }

    @Test
    fun findReturnsNullForEmptyHtml() {
        assertNull(DesktopHtmlSniffer.find("", "https://site.example.com/play/1"))
    }

    // ---- DesktopSniffer.needsSniffGuard ----

    @Test
    fun guardSkipsRealMediaDirectLinks() {
        assertFalse(DesktopSniffer.needsSniffGuard("https://cdn.example.com/v/1.m3u8"))
        assertFalse(DesktopSniffer.needsSniffGuard("https://cdn.example.com/v/1.mp4"))
    }

    @Test
    fun guardAcceptsPagesWithoutMediaSuffix() {
        assertTrue(DesktopSniffer.needsSniffGuard("https://site.example.com/play/12345"))
    }

    @Test
    fun guardSkipsProxyAndLoopback() {
        // proxy:// 由宿主自己的代理端口处理，回环地址是本机服务，都不该去嗅探
        assertFalse(DesktopSniffer.needsSniffGuard("https://api.example.com/proxy?url=https%3A%2F%2Fa"))
        assertFalse(DesktopSniffer.needsSniffGuard("http://127.0.0.1:9978/media/1.m3u8"))
        assertFalse(DesktopSniffer.needsSniffGuard("not-a-url"))
    }

    // ---- DesktopSniffer.needsHlsProbe ----

    @Test
    fun probeSkipsKnownMediaSuffixes() {
        assertFalse(DesktopSniffer.needsHlsProbe("https://cdn.example.com/v/1.m3u8"))
        assertFalse(DesktopSniffer.needsHlsProbe("https://cdn.example.com/v/1.mpd"))
        assertFalse(DesktopSniffer.needsHlsProbe("https://cdn.example.com/v/1.mp4?token=x"))
    }

    @Test
    fun probeAcceptsUrlsWithoutExtension() {
        // 这类地址既可能是 HLS 也可能是网页，必须发 Range 请求看前 64 字节
        assertTrue(DesktopSniffer.needsHlsProbe("https://cdn.example.com/live/stream123"))
    }

    @Test
    fun probeAcceptsUrlsHintingM3u8() {
        assertTrue(DesktopSniffer.needsHlsProbe("https://cdn.example.com/api/getm3u8?id=9"))
    }
}
