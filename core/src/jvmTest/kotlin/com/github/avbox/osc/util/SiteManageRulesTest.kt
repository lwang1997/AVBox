package com.github.avbox.osc.util

import com.github.avbox.osc.bean.SourceBean
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 订阅源站点管理规则：排序 / 隐藏 / 密码保护 / 会话解锁。 */
class SiteManageRulesTest {

    private val apiUrl = "http://example.com/config.json"

    @BeforeTest
    fun setUp() {
        KV.install(MemoryKeyValueStore())
        // 单例会话状态可能被上一个用例带过来，先回到干净状态
        SiteManageRules.lock()
        SiteManageRules.setPassword("")
    }

    @AfterTest
    fun tearDown() {
        KV.uninstall()
    }

    private fun site(key: String, name: String = key): SourceBean = SourceBean().apply {
        this.key = key
        this.name = name
    }

    @Test
    fun `order is applied and new sites append`() {
        val a = site("a")
        val b = site("b")
        val c = site("c")
        SiteManageRules.setOrder(apiUrl, listOf("c", "b"))

        val sorted = SiteManageRules.apply(listOf(a, b, c), apiUrl)
        assertEquals(listOf("c", "b", "a"), sorted.map { it.key })
    }

    @Test
    fun `hidden sites are filtered`() {
        val a = site("a")
        val b = site("b")
        SiteManageRules.setHidden(apiUrl, "a", true)

        val visible = SiteManageRules.apply(listOf(a, b), apiUrl)
        assertEquals(listOf("b"), visible.map { it.key })

        SiteManageRules.setHidden(apiUrl, "a", false)
        assertEquals(listOf("a", "b"), SiteManageRules.apply(listOf(a, b), apiUrl).map { it.key })
    }

    @Test
    fun `protected sites stay hidden until unlocked`() {
        val a = site("a")
        val b = site("b")
        SiteManageRules.setPassword("1234")
        SiteManageRules.setProtected(apiUrl, "b", true)

        assertEquals(listOf("a"), SiteManageRules.apply(listOf(a, b), apiUrl).map { it.key })

        assertFalse(SiteManageRules.verifyPassword("0000"))
        assertEquals(listOf("a"), SiteManageRules.apply(listOf(a, b), apiUrl).map { it.key })

        assertTrue(SiteManageRules.verifyPassword("1234"))
        assertTrue(SiteManageRules.isUnlocked())
        assertEquals(listOf("a", "b"), SiteManageRules.apply(listOf(a, b), apiUrl).map { it.key })

        // 手动锁定后重新隐藏
        SiteManageRules.lock()
        assertEquals(listOf("a"), SiteManageRules.apply(listOf(a, b), apiUrl).map { it.key })
    }

    @Test
    fun `password is required before verification`() {
        assertFalse(SiteManageRules.hasPassword())
        assertFalse(SiteManageRules.verifyPassword(""))
        assertFalse(SiteManageRules.verifyPassword("anything"))
    }

    @Test
    fun `protected sites show when password is cleared`() {
        val a = site("a")
        val b = site("b")
        SiteManageRules.setPassword("1234")
        SiteManageRules.setProtected(apiUrl, "b", true)
        assertEquals(listOf("a"), SiteManageRules.apply(listOf(a, b), apiUrl).map { it.key })

        // 清除密码后保护名单不再生效，避免站点永久不可见
        SiteManageRules.setPassword("")
        assertEquals(listOf("a", "b"), SiteManageRules.apply(listOf(a, b), apiUrl).map { it.key })
    }

    @Test
    fun `isSiteHidden follows hidden and password state`() {
        SiteManageRules.setHidden(apiUrl, "a", true)
        assertTrue(SiteManageRules.isSiteHidden(apiUrl, "a"))
        SiteManageRules.setHidden(apiUrl, "a", false)
        assertFalse(SiteManageRules.isSiteHidden(apiUrl, "a"))

        SiteManageRules.setProtected(apiUrl, "a", true)
        // 没设密码时保护不生效
        assertFalse(SiteManageRules.isSiteHidden(apiUrl, "a"))

        SiteManageRules.setPassword("1234")
        // 锁定态：受保护站点视为隐藏（观看记录同样隐藏）
        assertTrue(SiteManageRules.isSiteHidden(apiUrl, "a"))
        SiteManageRules.verifyPassword("1234")
        assertFalse(SiteManageRules.isSiteHidden(apiUrl, "a"))

        assertFalse(SiteManageRules.isSiteHidden(apiUrl, ""))
    }

    @Test
    fun `state is isolated per subscription`() {
        val other = "http://example.com/other.json"
        val a = site("a")
        val b = site("b")
        SiteManageRules.setHidden(apiUrl, "a", true)

        assertEquals(listOf("b"), SiteManageRules.apply(listOf(a, b), apiUrl).map { it.key })
        // 另一份订阅源不受影响
        assertEquals(listOf("a", "b"), SiteManageRules.apply(listOf(a, b), other).map { it.key })
    }

    @Test
    fun `ordered keeps every site for manage panel`() {
        val a = site("a")
        val b = site("b")
        SiteManageRules.setHidden(apiUrl, "a", true)
        SiteManageRules.setOrder(apiUrl, listOf("b", "a"))

        // 管理面板要看到全部站点（隐藏的也在），只是按保存顺序排列
        assertEquals(listOf("b", "a"), SiteManageRules.ordered(listOf(a, b), apiUrl).map { it.key })
    }
}
