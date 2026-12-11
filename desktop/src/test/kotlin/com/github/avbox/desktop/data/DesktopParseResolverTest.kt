package com.github.avbox.desktop.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 解析线路的纯函数部分（不联网、不启浏览器）。
 *
 * 这里钉住两件事：
 * 1. 接口地址拼接——页址必须 urlencode，否则页址里的 `?` `&` 会把接口自己的 query 吃掉；
 * 2. 请求头合并——必须大小写不敏感覆盖，否则站点与 `ext` 各写一份 `User-Agent`
 *    会同时发两个同名头，部分站点直接回 400。
 */
class DesktopParseResolverTest {

    // ---- endpointOf ----

    @Test
    fun endpointAppendsWhenNoPlaceholder() {
        val endpoint = DesktopParseResolver.endpointOf("https://parse.example.com/?url=", "https://v.qq.com/x/1.html")
        assertTrue(endpoint.startsWith("https://parse.example.com/?url="))
        assertTrue(endpoint.endsWith("https%3A%2F%2Fv.qq.com%2Fx%2F1.html"))
    }

    @Test
    fun endpointEncodesQueryInsidePageUrl() {
        val pageUrl = "https://v.qq.com/x/1.html?cid=abc&id=9"
        val endpoint = DesktopParseResolver.endpointOf("https://p.example.com/{url}/play", pageUrl)
        assertEquals("https://p.example.com/https%3A%2F%2Fv.qq.com%2Fx%2F1.html%3Fcid%3Dabc%26id%3D9/play", endpoint)
    }

    @Test
    fun endpointReplacesEveryPlaceholder() {
        val pageUrl = "https://a.example.com/v/1"
        val endpoint = DesktopParseResolver.endpointOf("https://p.example.com/?u={url}&back={url}", pageUrl)
        val encoded = "https%3A%2F%2Fa.example.com%2Fv%2F1"
        assertEquals("https://p.example.com/?u=$encoded&back=$encoded", endpoint)
    }

    // ---- mergeHeaders ----

    @Test
    fun mergeHeadersOverridesCaseInsensitively() {
        val merged = DesktopParseResolver.mergeHeaders(
            mapOf("User-Agent" to "site-agent", "Referer" to "https://site.example.com"),
            mapOf("user-agent" to "parse-agent"),
        )
        assertEquals(2, merged.size)
        assertEquals(listOf("user-agent"), merged.keys.filter { it.equals("User-Agent", ignoreCase = true) })
        assertEquals("parse-agent", merged["user-agent"])
        assertEquals("https://site.example.com", merged["Referer"])
    }

    @Test
    fun mergeHeadersKeepsDistinctKeys() {
        val merged = DesktopParseResolver.mergeHeaders(
            mapOf("Referer" to "r1"),
            mapOf("Origin" to "o1"),
        )
        assertEquals(2, merged.size)
        assertEquals("r1", merged["Referer"])
        assertEquals("o1", merged["Origin"])
    }

    /** 空值不能变成「发一个空头」，okhttp/mpv 都会照发。 */
    @Test
    fun mergeHeadersDropsBlankValues() {
        val merged = DesktopParseResolver.mergeHeaders(
            mapOf("Referer" to "r1"),
            mapOf("Referer" to "  ", "Origin" to ""),
        )
        assertEquals(mapOf("Referer" to "r1"), merged)
    }

    // ---- extHeaders ----

    @Test
    fun extHeadersReadsHeaderObject() {
        val ext = """{"header":{"User-Agent":"ext-agent","Referer":"https://ext.example.com"}}"""
        val headers = DesktopParseResolver.extHeaders(ext)
        assertEquals("ext-agent", headers["User-Agent"])
        assertEquals("https://ext.example.com", headers["Referer"])
    }

    @Test
    fun extHeadersAcceptsPluralKey() {
        val headers = DesktopParseResolver.extHeaders("""{"headers":{"Cookie":"a=1"}}""")
        assertEquals(mapOf("Cookie" to "a=1"), headers)
    }

    @Test
    fun extHeadersToleratesBrokenJson() {
        assertTrue(DesktopParseResolver.extHeaders("{not json").isEmpty())
        assertTrue(DesktopParseResolver.extHeaders("").isEmpty())
        assertTrue(DesktopParseResolver.extHeaders("""{"other":1}""").isEmpty())
        assertNull(DesktopParseResolver.extHeaders("""{"header":"not-an-object"}""")["User-Agent"])
    }
}
