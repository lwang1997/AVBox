package com.github.avbox.desktop.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 清理器的纯逻辑测试（不发真实网络请求，只验证站点映射与凭证路径）。 */
class DesktopPanTempCleanerTest {

    @Test
    fun `unsupported site is a no-op`() {
        // 不支持的站点立即返回，不触碰网络/凭证（单测不发真实请求）
        val other = DesktopPanTempCleaner.clean("baidu")
        assertEquals("baidu", other.site)
        assertEquals(0, other.deleted)
        assertTrue(other.message.contains("不支持"), other.message)
    }

    @Test
    fun `cleanAfter is a no-op for unsupported site`() {
        // 不支持的站点不应往清理线程池丢任务（也不该抛异常）
        DesktopPanTempCleaner.cleanAfter("baidu")
        DesktopPanTempCleaner.cleanAfter("")
    }

    @Test
    fun `cookie file path follows jar convention`() {
        val q = DesktopPanTempCleaner.cookieFile("quark")
        val u = DesktopPanTempCleaner.cookieFile("uc")
        val b = DesktopPanTempCleaner.cookieFile("baidu")
        assertTrue(q?.name == "quark_cookie.txt", "quark 凭证名应和 jar 一致")
        assertTrue(u?.name == "uc_cookie.txt", "uc 凭证名应和 jar 一致")
        assertEquals(null, b, "百度没有临时目录清理，不该有凭证文件")
        assertTrue(q.parentFile.name == "TVBox", "凭证应放在 TVBox 目录")
    }
}
