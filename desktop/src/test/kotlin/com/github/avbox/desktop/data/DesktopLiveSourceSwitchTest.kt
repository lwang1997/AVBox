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
 * `lives` 数组里的多个「直播源定义」：选中下标存 KV `live_group_index`，
 * 越界要夹紧（配置换过之后旧下标往往超范围），切换要清掉直播缓存。
 */
class DesktopLiveSourceSwitchTest {

    private val config = """
        {
          "sites": [],
          "lives": [
            {"name":"A","type":0,"url":"http://example.com/a.m3u"},
            {"name":"B","type":0,"url":"http://example.com/b.m3u"}
          ]
        }
    """.trimIndent()

    private lateinit var dir: File
    private lateinit var repo: DesktopConfigRepository

    @BeforeTest
    fun setUp() {
        KV.install(MemoryKeyValueStore())
        dir = File(System.getProperty("java.io.tmpdir"), "avbox-live-src-" + System.nanoTime())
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
    fun collectsAllSources() {
        assertEquals(listOf("A", "B"), repo.liveSources().map { it.name })
        assertEquals("http://example.com/a.m3u", repo.liveSourceUrl())
    }

    @Test
    fun switchToSecondSource() {
        repo.switchLiveSource(1)
        assertEquals(1, repo.liveSourceIndex)
        assertEquals("B", repo.activeLiveSource()?.name)
        assertEquals("http://example.com/b.m3u", repo.liveSourceUrl())
    }

    @Test
    fun outOfRangeSwitchIsIgnored() {
        repo.switchLiveSource(5)
        assertEquals(0, repo.liveSourceIndex)
        assertEquals("A", repo.activeLiveSource()?.name)
    }

    @Test
    fun staleIndexFromKvIsClamped() {
        KV.put(KVKeys.LIVE_GROUP_INDEX, 9)
        assertEquals(1, repo.liveSourceIndex, "换配置后旧下标超范围，应夹到最后一个源")
        assertEquals("B", repo.activeLiveSource()?.name)
    }

    @Test
    fun standaloneLiveUrlWinsOverInlineSources() {
        repo.switchLiveTo("http://example.com/standalone.m3u")
        assertEquals("http://example.com/standalone.m3u", repo.liveSourceUrl())
    }
}
