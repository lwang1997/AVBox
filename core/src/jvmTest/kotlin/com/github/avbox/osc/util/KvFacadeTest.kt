package com.github.avbox.osc.util

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 验证纯 JVM 版 KV 门面：类型往返、原始串搬运、前缀枚举。
 *
 * 这层是 `:core` 里所有 data 类的存储基础，Android 端与桌面端靠它共用同一套编解码。
 */
class KvFacadeTest {

    private val store = MemoryKeyValueStore()

    @AfterTest
    fun tearDown() {
        KV.uninstall()
    }

    private fun install() = KV.install(store)

    @Test
    fun `string round trip`() {
        install()
        assertTrue(KV.put("k_str", "hello"))
        assertEquals("hello", KV.get("k_str", ""))
        // 未在 KVKeySpec 注册的 key 无法在「无默认值」时推断类型，只能走带默认值的读取
        assertNull(KV.get<String>("k_str"))
    }

    @Test
    fun `primitive round trip keeps type`() {
        install()
        KV.put("k_int", 42)
        KV.put("k_bool", true)
        KV.put("k_long", 9_000_000_000L)

        assertEquals(42, KV.get("k_int", 0))
        assertEquals(true, KV.get("k_bool", false))
        assertEquals(9_000_000_000L, KV.get("k_long", 0L))
    }

    @Test
    fun `registered key resolves type without default`() {
        install()
        KV.put(KVKeys.HISTORY_NUM, 12)
        // key 在 KVKeySpec 里注册为 Int，因此无默认值也能还原类型
        assertEquals(12, KV.get<Int>(KVKeys.HISTORY_NUM))
    }

    @Test
    fun `list round trip`() {
        install()
        val lines = arrayListOf("http://a", "http://b")
        KV.put(KVKeys.API_LINE_LIST, lines)
        assertEquals(lines, KV.get(KVKeys.API_LINE_LIST, ArrayList<String>()))
    }

    @Test
    fun `missing key returns default`() {
        install()
        assertEquals("fallback", KV.get("nope", "fallback"))
        assertEquals(7, KV.get("nope", 7))
        assertNull(KV.get<String>("nope"))
    }

    @Test
    fun `null put removes key`() {
        install()
        KV.put("k_tmp", "x")
        assertTrue(KV.contains("k_tmp"))
        KV.put("k_tmp", null)
        assertFalse(KV.contains("k_tmp"))
    }

    @Test
    fun `delete and keys prefix`() {
        install()
        KV.put("cache_1", "a")
        KV.put("cache_2", "b")
        KV.put("other", "c")

        assertEquals(setOf("cache_1", "cache_2"), KV.keys("cache_").toSet())
        KV.delete("cache_1")
        assertEquals(listOf("cache_2"), KV.keys("cache_"))
        assertEquals(listOf("other"), KV.keys("oth"))
    }

    @Test
    fun `raw get and put move value without decoding`() {
        install()
        KV.put("k_raw", "payload")
        val raw = KV.rawGet("k_raw")
        assertTrue(raw != null)

        val other = MemoryKeyValueStore()
        other.putRaw("k_copied", raw!!)
        KV.install(other)
        assertEquals("payload", KV.get("k_copied", ""))
    }

    @Test
    fun `uninstalled store fails loudly`() {
        KV.uninstall()
        var thrown = false
        try {
            KV.get("anything", "")
        } catch (e: IllegalStateException) {
            thrown = true
        }
        assertTrue(thrown, "未安装后端时应抛出 IllegalStateException")
    }
}
