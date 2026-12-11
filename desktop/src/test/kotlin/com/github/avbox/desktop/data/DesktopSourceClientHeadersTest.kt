package com.github.avbox.desktop.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * 播放头合并（`mergedHeaders`）：播放接口回的 header 与站点配置的 header 合并。
 *
 * 出错的真实症状是「视频能起播但请求被 CDN 400」，抓包只看到头数量正常、
 * 实际发了两个 `User-Agent`——站点写 `User-Agent`、接口回 `user-agent` 时大小写不敏感去重失效。
 */
class DesktopSourceClientHeadersTest {

    private fun Map<String, String>.keysIgnoreCase(name: String) =
        keys.filter { it.equals(name, ignoreCase = true) }

    @Test
    fun playHeadersTakePriorityOverSiteHeaders() {
        val merged = DesktopSourceClient.mergePlayHeaders(
            playHeaders = mapOf("Referer" to "https://play.example.com/"),
            siteHeaders = mapOf("Referer" to "https://site.example.com/"),
        )
        assertEquals("https://play.example.com/", merged["Referer"])
        assertEquals(1, merged.keysIgnoreCase("Referer").size)
    }

    @Test
    fun duplicateUserAgentDifferentCaseCollapsesToOne() {
        val merged = DesktopSourceClient.mergePlayHeaders(
            playHeaders = mapOf("user-agent" to "play-agent"),
            siteHeaders = mapOf("User-Agent" to "site-agent"),
        )
        val uaKeys = merged.keysIgnoreCase("User-Agent")
        assertEquals(1, uaKeys.size, "同名不同大小写的头必须只剩一个，实际=" + uaKeys)
        assertEquals("play-agent", merged[uaKeys.single()])
    }

    @Test
    fun defaultUserAgentFilledWhenBothSidesAbsent() {
        val merged = DesktopSourceClient.mergePlayHeaders(
            playHeaders = mapOf("Referer" to "https://a.example.com/"),
            siteHeaders = emptyMap(),
        )
        val ua = assertNotNull(merged.keysIgnoreCase("User-Agent").singleOrNull(), "缺少 UA 时要用默认 UA 兜底")
        assertTrue(merged.getValue(ua).contains("Mozilla/5.0"))
    }

    @Test
    fun defaultUserAgentNotOverriddenWhenSiteProvidesIt() {
        val merged = DesktopSourceClient.mergePlayHeaders(
            playHeaders = emptyMap(),
            siteHeaders = mapOf("User-Agent" to "site-agent"),
            defaultUserAgent = "default-agent",
        )
        assertEquals("site-agent", merged["User-Agent"])
        assertEquals(1, merged.keysIgnoreCase("User-Agent").size)
    }

    @Test
    fun blankKeysAreDropped() {
        val merged = DesktopSourceClient.mergePlayHeaders(
            playHeaders = mapOf("" to "x", "  " to "y", "Referer" to "https://a.example.com/"),
            siteHeaders = emptyMap(),
        )
        assertTrue(merged.keys.none { it.isBlank() }, "空 key 不能进请求头，实际=" + merged.keys)
        assertEquals(2, merged.size, "只应剩 Referer + 默认 UA，实际=" + merged)
    }

    @Test
    fun keyOrderIsPlayThenSite() {
        val merged = DesktopSourceClient.mergePlayHeaders(
            playHeaders = mapOf("A" to "1"),
            siteHeaders = mapOf("B" to "2"),
            defaultUserAgent = "default-agent",
        )
        assertEquals(listOf("A", "B", "User-Agent"), merged.keys.toList())
    }

    @Test
    fun emptyHeadersStillProduceDefaultUserAgent() {
        val merged = DesktopSourceClient.mergePlayHeaders(
            playHeaders = emptyMap(),
            siteHeaders = emptyMap(),
            defaultUserAgent = "default-agent",
        )
        assertEquals(mapOf("User-Agent" to "default-agent"), merged)
    }
}
