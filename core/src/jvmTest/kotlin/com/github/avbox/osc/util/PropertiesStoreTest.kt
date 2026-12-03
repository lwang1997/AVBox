package com.github.avbox.osc.util

import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 验证 [PropertiesFileStore] 与上游桌面版 `~/.avbox/kv.properties` 的互通性。
 *
 * 上游把非字符串值**直接**写成 JSON（不带 Android 端的 `\u0001json:` 前缀），
 * 所以这里既要测自己写入再读回，也要测读上游格式的历史文件。
 */
class PropertiesStoreTest {

    private val dir: File = Files.createTempDirectory("avbox-kv-test").toFile()

    @AfterTest
    fun tearDown() {
        KV.uninstall()
        dir.deleteRecursively()
    }

    @Test
    fun `round trip through properties file`() {
        val store = PropertiesFileStore(dir)
        KV.install(store)

        KV.put(KVKeys.API_URL, "http://192.210.228.222:18080/sites.json")
        KV.put(KVKeys.HISTORY_NUM, 12)
        KV.put(KVKeys.API_LINE_LIST, arrayListOf("线路A", "线路B"))

        // 重新打开同一目录，模拟重启
        val reopened = PropertiesFileStore(dir)
        KV.install(reopened)

        assertEquals("http://192.210.228.222:18080/sites.json", KV.get(KVKeys.API_URL, ""))
        assertEquals(12, KV.get(KVKeys.HISTORY_NUM, 0))
        assertEquals(listOf("线路A", "线路B"), KV.get(KVKeys.API_LINE_LIST, ArrayList<String>()))
    }

    @Test
    fun `reads upstream properties without json prefix`() {
        val file = File(dir, "kv.properties")
        file.writeText(
            """
            #AVBox desktop kv
            api_url=http\://192.210.228.222\:18080/sites.json
            history_num=3
            desktop_window_width=1280
            cache_tmdb_hits_abc={"page":1,"total":2}
            """.trimIndent(),
            Charsets.ISO_8859_1,
        )

        KV.install(PropertiesFileStore(dir))

        assertEquals("http://192.210.228.222:18080/sites.json", KV.get(KVKeys.API_URL, ""))
        assertEquals(3, KV.get(KVKeys.HISTORY_NUM, 0))
        assertEquals("1280", KV.get("desktop_window_width", ""))
        // 未注册的 key + 非字符串默认值：按 JSON 容器解析（Gson 会把数字读成 Double）
        val hits = KV.get("cache_tmdb_hits_abc", HashMap<String, Any>())
        assertEquals(setOf("page", "total"), hits.keys)
        assertEquals(2.0, hits["total"])
    }

    @Test
    fun `written value keeps upstream shape`() {
        KV.install(PropertiesFileStore(dir))
        KV.put("cache_probe", mapOf("a" to 1))

        val text = File(dir, "kv.properties").readText(Charsets.ISO_8859_1)
        assertTrue(!text.contains("json:"), "不应写出内部前缀，实际：$text")
        // 与上游一致：标准 Properties.store，value 内的 ':' 转义成 '\:'
        assertTrue(text.contains("cache_probe={\"a\"\\:1}"), "落盘格式应与上游一致，实际：$text")
        assertEquals(1.0, KV.get("cache_probe", HashMap<String, Any>())["a"])
    }

    @Test
    fun `non ascii is written as unicode escape`() {
        KV.install(PropertiesFileStore(dir))
        KV.put(KVKeys.API_URL, "线路A")

        val text = File(dir, "kv.properties").readText(Charsets.ISO_8859_1)
        assertTrue(text.contains("\\u7EBF\\u8DEFA"), "中文应转成 \\uXXXX，实际：$text")
        assertEquals("线路A", KV.get(KVKeys.API_URL, ""))
    }

    @Test
    fun `keys from upstream file are enumerable`() {
        val file = File(dir, "kv.properties")
        file.writeText("desktop_home_key=abc\nother=1\n", Charsets.ISO_8859_1)

        KV.install(PropertiesFileStore(dir))
        assertEquals(listOf("desktop_home_key"), KV.keys("desktop_"))
    }
}
