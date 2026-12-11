package com.github.avbox.desktop.data

import com.github.avbox.osc.util.KV
import com.github.avbox.osc.util.KVKeys
import com.github.avbox.osc.util.MemoryKeyValueStore
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 首页源的选择顺序：记住的站点 > `indexs == 1` > 第一个非隐藏源。
 *
 * 记忆值只写 KV（`desktop_home_source`），站点被删/隐藏或换了订阅配置时必须能自动回退，
 * 否则首页会空白（`source == null` 时首页连请求都不发）。
 */
class DesktopHomeSourceTest {

    private val config = """
        {
          "sites": [
            {"key":"a","name":"A","type":1,"api":"http://a/"},
            {"key":"b","name":"B","type":1,"api":"http://b/"},
            {"key":"c","name":"C","type":1,"api":"http://c/","indexs":1}
          ]
        }
    """.trimIndent()

    private lateinit var dir: File
    private lateinit var repo: DesktopConfigRepository

    @BeforeTest
    fun setUp() {
        KV.install(MemoryKeyValueStore())
        dir = File(System.getProperty("java.io.tmpdir"), "avbox-home-source-" + System.nanoTime())
        dir.mkdirs()
        repo = DesktopConfigRepository(dir)
        repo.parse("http://localhost/config.json", config)
    }

    @AfterTest
    fun tearDown() {
        KV.uninstall()
        dir.deleteRecursively()
    }

    @Test
    fun defaultsToIndexSource() {
        assertEquals("c", repo.homeSource()?.key)
    }

    @Test
    fun remembersPickedSource() {
        repo.rememberSource("b")
        assertEquals("b", repo.rememberedSourceKey())
        assertEquals("b", repo.homeSource()?.key)
        assertEquals("b", KV.get<String>(KVKeys.DESKTOP_HOME_SOURCE, ""))
    }

    @Test
    fun unknownKeyFallsBackToConfigDefault() {
        repo.rememberSource("gone")
        assertEquals("c", repo.homeSource()?.key)
    }

    @Test
    fun hiddenRememberedSourceFallsBack() {
        repo.rememberSource("b")
        repo.parse(
            "http://localhost/config.json",
            """
            {
              "sites": [
                {"key":"a","name":"A","type":1,"api":"http://a/"},
                {"key":"b","name":"B","type":1,"api":"http://b/","hide":1},
                {"key":"c","name":"C","type":1,"api":"http://c/","indexs":1}
              ]
            }
            """.trimIndent(),
        )
        assertEquals("c", repo.homeSource()?.key)
    }

    @Test
    fun switchingConfigClearsRememberedSource() {
        repo.rememberSource("b")
        repo.switchTo("http://localhost/other.json")
        assertEquals("", repo.rememberedSourceKey())
    }
}
