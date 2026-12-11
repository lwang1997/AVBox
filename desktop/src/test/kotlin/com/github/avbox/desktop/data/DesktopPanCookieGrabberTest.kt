package com.github.avbox.desktop.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * CDP 取回的 Cookie 列表 → 交给 jar 的 Cookie 头。
 *
 * 关键点：
 * - 必须按 host 过滤（浏览器配置目录里躺着一堆别的站点的 Cookie，混进去 jar 侧会出错）；
 * - 过期的不带；
 * - 登录态键排前面，方便日志核对。
 */
class DesktopPanCookieGrabberTest {

    private val quark = DesktopPanLogin.target("quark")!!
    private val baidu = DesktopPanLogin.target("baidu")!!

    private fun cookie(
        name: String,
        value: String = "v",
        domain: String = "pan.quark.cn",
        path: String = "/",
        expires: Double = -1.0,
    ) = DesktopPanCookieGrabber.Cookie(name, value, domain, path, expires, httpOnly = true)

    @Test
    fun keepsOnlyCookiesForTargetHost() {
        val header = DesktopPanCookieGrabber.headerFor(
            quark,
            listOf(
                cookie("__puus", "abc"),
                cookie("ctoken", "c1"),
                // 子域/父域的 domain cookie 要保留
                cookie("_UP_A4A_11_", "u1", domain = ".quark.cn"),
                cookie("b-user-id", "u2", domain = "pan.quark.cn"),
                // 别的站点必须剔除
                cookie("BAIDUID", "b1", domain = ".baidu.com"),
                cookie("BDUSS", "b2", domain = "pan.baidu.com"),
            ),
        )
        assertTrue(header.contains("__puus=abc"))
        assertTrue(header.contains("ctoken=c1"))
        assertTrue(header.contains("_UP_A4A_11_=u1"))
        assertFalse(header.contains("BAIDUID"))
        assertFalse(header.contains("BDUSS"))
    }

    @Test
    fun dropsExpiredAndEmptyCookies() {
        val past = (System.currentTimeMillis() / 1000.0) - 3600
        val future = (System.currentTimeMillis() / 1000.0) + 3600
        val header = DesktopPanCookieGrabber.headerFor(
            quark,
            listOf(
                cookie("gone", "x", expires = past),
                cookie("alive", "y", expires = future),
                cookie("empty", ""),
                cookie("__puus", "ok"),
            ),
        )
        assertFalse(header.contains("gone="))
        assertTrue(header.contains("alive=y"))
        assertFalse(header.contains("empty="))
        assertTrue(header.contains("__puus=ok"))
    }

    @Test
    fun loginKeysGoFirstSoLogsAreReadable() {
        val header = DesktopPanCookieGrabber.headerFor(
            quark,
            listOf(
                cookie("ctoken", "c1"),
                cookie("b-user-id", "u1"),
                cookie("__puus", "p1"),
            ),
        )
        assertTrue(header.startsWith("__puus=p1"))
    }

    @Test
    fun anonymousQuarkIsNotLoggedIn() {
        // 匿名访客只有 ctoken / b-user-id，不能当登录态（否则会存一份无效 Cookie）
        val header = DesktopPanCookieGrabber.headerFor(
            quark,
            listOf(cookie("ctoken", "c1"), cookie("b-user-id", "u1")),
        )
        assertFalse(DesktopPanLogin.looksLoggedIn(quark, header))
    }

    @Test
    fun loggedInQuarkIsDetected() {
        val header = DesktopPanCookieGrabber.headerFor(
            quark,
            listOf(cookie("ctoken", "c1"), cookie("__puus", "p1")),
        )
        assertTrue(DesktopPanLogin.looksLoggedIn(quark, header))
    }

    @Test
    fun baiduUsesItsOwnCookies() {
        val header = DesktopPanCookieGrabber.headerFor(
            baidu,
            listOf(
                cookie("BAIDUID", "anon", domain = ".baidu.com"),
                cookie("BDUSS", "logged", domain = ".baidu.com"),
                cookie("__puus", "quark", domain = "pan.quark.cn"),
            ),
        )
        assertTrue(header.contains("BDUSS=logged"))
        assertFalse(header.contains("__puus"))
        assertTrue(DesktopPanLogin.looksLoggedIn(baidu, header))
        // 只有 BAIDUID 时不算登录
        val anon = DesktopPanCookieGrabber.headerFor(baidu, listOf(cookie("BAIDUID", "x", domain = ".baidu.com")))
        assertFalse(DesktopPanLogin.looksLoggedIn(baidu, anon))
    }

    @Test
    fun semicolonInsideValueWouldBreakHeader() {
        val header = DesktopPanCookieGrabber.headerFor(quark, listOf(cookie("bad", "a;b")))
        assertEquals("", header)
    }
}
