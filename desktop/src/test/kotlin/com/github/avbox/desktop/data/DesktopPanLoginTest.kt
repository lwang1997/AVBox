package com.github.avbox.desktop.data

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * 网盘登录落盘：jar 读的是 `TVBox/quark_cookie.txt` 里的 `{"cookie":"…"}`，
 * 这里保证写入格式、读取、登录态判断、清理四件事不跑偏。
 */
class DesktopPanLoginTest {

    private lateinit var root: File
    private val quark = DesktopPanLogin.target("quark")!!

    @Before
    fun setUp() {
        root = Files.createTempDirectory("avbox-pan").toFile()
        DesktopPanLogin.overrideRoot = root
    }

    @After
    fun tearDown() {
        DesktopPanLogin.overrideRoot = null
        root.deleteRecursively()
    }

    @Test
    fun savesCookieAsJarReadableJson() {
        assertTrue(DesktopPanLogin.save(quark, " __puus=abc; b-user-id=u1 "))
        val file = File(root, "quark_cookie.txt")
        assertTrue(file.isFile)
        // jar 用 new JSONObject(text).optString("cookie") 读，必须是 JSON 对象且 key 为 cookie
        assertEquals("{\"cookie\":\"__puus=abc; b-user-id=u1\"}", file.readText())
        assertEquals("__puus=abc; b-user-id=u1", DesktopPanLogin.savedCookie(quark))
        assertTrue(DesktopPanLogin.isLoggedIn(quark))
    }

    @Test
    fun rejectsBlankCookie() {
        assertFalse(DesktopPanLogin.save(quark, "   "))
        assertFalse(File(root, "quark_cookie.txt").exists())
        assertFalse(DesktopPanLogin.isLoggedIn(quark))
    }

    @Test
    fun looksLoggedInRequiresLoginKey() {
        assertFalse(DesktopPanLogin.looksLoggedIn(quark, ""))
        // 匿名访客夸克也会下发 ctoken / b-user-id，不能当成登录态
        assertFalse(DesktopPanLogin.looksLoggedIn(quark, "ctoken=abc; b-user-id=99; isQuark.sig=x"))
        assertTrue(DesktopPanLogin.looksLoggedIn(quark, "a=1; __pus=99"))
        assertTrue(DesktopPanLogin.looksLoggedIn(quark, "__puus=xx"))
    }

    @Test
    fun clearRemovesCookieFile() {
        DesktopPanLogin.save(quark, "__puus=1")
        assertTrue(DesktopPanLogin.clear(quark))
        assertFalse(DesktopPanLogin.isLoggedIn(quark))
    }

    @Test
    fun savedCookieToleratesBrokenJson() {
        File(root, "quark_cookie.txt").writeText("not-json")
        assertEquals("", DesktopPanLogin.savedCookie(quark))
    }

    @Test
    fun ucUsesItsOwnFile() {
        val uc = DesktopPanLogin.target("uc")!!
        DesktopPanLogin.save(uc, "__puus=uc")
        assertTrue(File(root, "uc_cookie.txt").isFile)
        assertFalse(File(root, "quark_cookie.txt").exists())
    }

    @Test
    fun baiduWritesJarPanBaiduFile() {
        val baidu = DesktopPanLogin.target("baidu")!!
        // jar: merge.b.j 用 /baidu.txt 的 "cookie" 字段，格式与夸克一致
        assertEquals("baidu.txt", baidu.fileName)
        assertTrue(DesktopPanLogin.save(baidu, "BDUSS=abc; STOKEN=def; BAIDUID=x"))
        val file = File(root, "baidu.txt")
        assertTrue(file.isFile)
        assertTrue(file.readText().startsWith("{\"cookie\":\"BDUSS=abc"))
        assertEquals("BDUSS=abc", DesktopPanLogin.savedCookie(baidu).substringBefore(";"))
    }

    @Test
    fun baiduAnonymousCookieIsNotLogin() {
        val baidu = DesktopPanLogin.target("baidu")!!
        // 未登录的百度也只下发 BAIDUID，不能当成登录态
        assertFalse(DesktopPanLogin.looksLoggedIn(baidu, "BAIDUID=123:FG=1"))
        assertTrue(DesktopPanLogin.looksLoggedIn(baidu, "BAIDUID=123; BDUSS=xyz"))
    }

    @Test
    fun targetsCoverCookieBasedPansOnly() {
        // 只有凭证是 `{"cookie":"…"}` 的网盘才能在桌面用网页登录适配
        assertEquals(listOf("quark", "uc", "baidu"), DesktopPanLogin.targets.map { it.id })
    }

    @Test
    fun quarkCredentialCarriesNicknameAndMemberType() {
        // jar 把夸克凭证反序列化成 merge.i.d，判据 d() 要求 cookie/nickname/member_type 三个都非空
        assertTrue(DesktopPanLogin.save(quark, "__puus=1", DesktopPanLogin.Account("小明", "NORMAL")))
        val text = File(root, "quark_cookie.txt").readText()
        assertTrue(text.contains("\"cookie\":\"__puus=1\""))
        assertTrue(text.contains("\"nickname\":\"小明\""))
        assertTrue(text.contains("\"member_type\":\"NORMAL\""))
        assertEquals("小明", DesktopPanLogin.savedAccount(quark)?.nickname)
        assertEquals("NORMAL", DesktopPanLogin.savedAccount(quark)?.memberType)
        assertFalse(DesktopPanLogin.needsRepair(quark))
    }

    @Test
    fun cookieOnlyCredentialNeedsRepair() {
        // v1.5.1 及更早写出来的就是这样：jar 会当成「未登录」，播放报「还未登录夸克账号」
        DesktopPanLogin.save(quark, "__puus=1")
        assertTrue(DesktopPanLogin.isLoggedIn(quark))
        assertEquals(null, DesktopPanLogin.savedAccount(quark))
        assertTrue(DesktopPanLogin.needsRepair(quark))
    }

    @Test
    fun baiduDoesNotNeedNickname() {
        val baidu = DesktopPanLogin.target("baidu")!!
        DesktopPanLogin.save(baidu, "BDUSS=x; STOKEN=y")
        assertFalse(DesktopPanLogin.needsRepair(baidu))
        assertEquals(null, DesktopPanLogin.savedAccount(baidu))
    }

    @Test
    fun repairSkipsPansWithoutStoredCookie() {
        // 没登录过就不该去请求账号接口（离线/断网时也不该被这里拖住）
        assertFalse(DesktopPanLogin.needsRepair(quark))
        assertFalse(DesktopPanLogin.needsRepair(DesktopPanLogin.target("uc")!!))
    }
}
