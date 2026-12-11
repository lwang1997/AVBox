package com.github.avbox.osc.util

import okhttp3.Request
import java.net.URLEncoder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 海报地址内嵌请求头的解析。
 *
 * 这段逻辑手机端和桌面端共用（`VodImages` / 桌面 ImageLoader 挂同一个 interceptor），
 * 出错的表现是「海报全黑但视频正常」，很难从界面反推，所以行为要用测试钉死。
 *
 * 注意：`:core:jvmTest` 走 JUnit Platform，只认 `kotlin.test.Test`；
 * 写 `org.junit.Test` 的用例会被静默跳过（`HistoryMergeTest` 就是这么漏掉的）。
 */
class VodPicHeadersTest {

    @Test
    fun parseSplitsUrlAndHeaders() {
        val raw = "https://img2.doubanio.com/view/photo/s_ratio_poster/public/p1.jpg" +
            "@Referer=https://api.douban.com/@User-Agent=Mozilla/5.0 (Windows NT 10.0; Win64; x64)"
        val parsed = assertNotNull(VodPicHeaders.parse(raw))
        assertEquals("https://img2.doubanio.com/view/photo/s_ratio_poster/public/p1.jpg", parsed.first)
        assertEquals("https://api.douban.com/", parsed.second["Referer"])
        assertEquals("Mozilla/5.0 (Windows NT 10.0; Win64; x64)", parsed.second["User-Agent"])
    }

    @Test
    fun parseIgnoresPlainAndDataUrls() {
        // 普通地址原样用，不能因为少个 @ 就走改写分支
        assertNull(VodPicHeaders.parse("https://img2.doubanio.com/view/photo/a.jpg"))
        // data: 内联图里也可能带 @，必须先短路
        assertNull(VodPicHeaders.parse("data:image/png;base64,AAA@BBB"))
    }

    @Test
    fun parseDecodesHeadersJson() {
        val json = URLEncoder.encode("{\"X-Token\":\"abc\",\"Cookie\":\"sid=1\"}", "UTF-8")
        val parsed = assertNotNull(VodPicHeaders.parse("https://a/b.jpg@Headers=$json"))
        assertEquals("https://a/b.jpg", parsed.first)
        assertEquals("abc", parsed.second["X-Token"])
        assertEquals("sid=1", parsed.second["Cookie"])
    }

    @Test
    fun parseSkipsBrokenHeadersJson() {
        // @Headers 不是合法 JSON 时不能抛，退化成「只用显式的 @Referer」
        val parsed = assertNotNull(VodPicHeaders.parse("https://a/b.jpg@Headers=not-json@Referer=https://r/"))
        assertEquals("https://a/b.jpg", parsed.first)
        assertEquals("https://r/", parsed.second["Referer"])
    }

    @Test
    fun rewriteAppliesUrlAndHeaders() {
        val request = Request.Builder()
            .url("https://img2.doubanio.com/a.jpg@Referer=https://api.douban.com/")
            .build()
        val rewritten = VodPicHeaders.rewrite(
            request,
            "https://img2.doubanio.com/a.jpg",
            mapOf("Referer" to "https://api.douban.com/"),
        )
        assertEquals("https://img2.doubanio.com/a.jpg", rewritten.url.toString())
        assertEquals("https://api.douban.com/", rewritten.header("Referer"))
        assertTrue(rewritten.url.toString().indexOf('@') < 0)
    }
}
