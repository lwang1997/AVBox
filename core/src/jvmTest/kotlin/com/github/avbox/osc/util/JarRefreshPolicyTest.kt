package com.github.avbox.osc.util

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** [JarRefreshPolicy] 窗口与新鲜度判定：纯函数，不触 KV。 */
class JarRefreshPolicyTest {

    @Test
    fun allOptionsInUiOrder() {
        assertEquals(listOf("always", "6h", "12h", "never"), JarRefreshPolicy.ALL)
        assertEquals("12h", JarRefreshPolicy.DEFAULT)
    }

    @Test
    fun windowMsPerPolicy() {
        assertEquals(0L, JarRefreshPolicy.windowMs(JarRefreshPolicy.ALWAYS))
        assertEquals(6L * 60 * 60 * 1000, JarRefreshPolicy.windowMs(JarRefreshPolicy.SIX_HOURS))
        assertEquals(12L * 60 * 60 * 1000, JarRefreshPolicy.windowMs(JarRefreshPolicy.TWELVE_HOURS))
        assertEquals(Long.MAX_VALUE, JarRefreshPolicy.windowMs(JarRefreshPolicy.NEVER))
        // 脏值回退 12h
        assertEquals(12L * 60 * 60 * 1000, JarRefreshPolicy.windowMs("garbage"))
    }

    @Test
    fun alwaysNeverFresh() {
        val now = 1_000_000_000L
        assertFalse(JarRefreshPolicy.isFresh(JarRefreshPolicy.ALWAYS, now - 1, now))
        assertFalse(JarRefreshPolicy.isFresh(JarRefreshPolicy.ALWAYS, now, now))
    }

    @Test
    fun windowBoundaries() {
        val now = 1_000_000_000L
        val sixHours = 6L * 60 * 60 * 1000
        val twelveHours = 12L * 60 * 60 * 1000
        // 6h 档：刚过 6 小时不新鲜，差 1ms 还新鲜
        assertFalse(JarRefreshPolicy.isFresh(JarRefreshPolicy.SIX_HOURS, now - sixHours, now))
        assertTrue(JarRefreshPolicy.isFresh(JarRefreshPolicy.SIX_HOURS, now - sixHours + 1, now))
        // 12h 档：6 小时前的缓存仍新鲜
        assertTrue(JarRefreshPolicy.isFresh(JarRefreshPolicy.TWELVE_HOURS, now - sixHours, now))
        assertFalse(JarRefreshPolicy.isFresh(JarRefreshPolicy.TWELVE_HOURS, now - twelveHours, now))
    }

    @Test
    fun neverAlwaysFresh() {
        val now = 1_000_000_000L
        assertTrue(JarRefreshPolicy.isFresh(JarRefreshPolicy.NEVER, 0L, now))
        assertTrue(JarRefreshPolicy.isFresh(JarRefreshPolicy.NEVER, now - 30L * 24 * 60 * 60 * 1000, now))
    }

    @Test
    fun indexOfFallsBackToDefault() {
        assertEquals(0, JarRefreshPolicy.indexOf(JarRefreshPolicy.ALWAYS))
        assertEquals(3, JarRefreshPolicy.indexOf(JarRefreshPolicy.NEVER))
        assertEquals(JarRefreshPolicy.ALL.indexOf(JarRefreshPolicy.DEFAULT), JarRefreshPolicy.indexOf("garbage"))
    }
}
