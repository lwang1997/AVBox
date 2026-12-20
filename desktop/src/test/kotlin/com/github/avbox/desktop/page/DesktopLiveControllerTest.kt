package com.github.avbox.desktop.page

import com.github.avbox.desktop.data.DesktopConfigRepository
import com.github.avbox.osc.bean.LiveChannelGroup
import com.github.avbox.osc.bean.LiveChannelItem
import com.github.avbox.osc.util.KV
import com.github.avbox.osc.util.MemoryKeyValueStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 直播页状态机单测：验证重做后收敛到控制器的核心不变量——
 * 换源重置选中分组/密码态、切台 generation 递增、收藏持久化、密码分组校验。
 */
class DesktopLiveControllerTest {

    private val config = """
        {
          "sites": [],
          "lives": [
            {"group":"央视","channels":[
              {"name":"CCTV1","urls":["http://a/1.m3u8${'\$'}高清","http://a/2.m3u8${'\$'}标清"]},
              {"name":"CCTV2","urls":["http://a/3.m3u8"]}
            ]},
            {"group":"卫视_1234","channels":[
              {"name":"湖南卫视","urls":["http://a/4.m3u8"]}
            ]}
          ]
        }
    """.trimIndent()

    private lateinit var dir: File
    private lateinit var repo: DesktopConfigRepository
    private lateinit var scope: CoroutineScope
    private val messages = mutableListOf<String>()

    @BeforeTest
    fun setUp() {
        KV.install(MemoryKeyValueStore())
        dir = File(System.getProperty("java.io.tmpdir"), "avbox-live-ctrl-" + System.nanoTime())
        dir.mkdirs()
        repo = DesktopConfigRepository(dir)
        repo.parse("http://localhost/config.json", config)
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        messages.clear()
    }

    @AfterTest
    fun tearDown() {
        scope.cancel()
        KV.uninstall()
        dir.deleteRecursively()
    }

    private fun controller() = DesktopLiveController(repo, scope, onMessage = { messages += it })

    @Test
    fun initialStateSelectsFirstGroup() {
        val c = controller()
        assertEquals(0, c.state.value.selectedGroupIndex)
        assertEquals(2, c.state.value.groups.size)
    }

    @Test
    fun passwordGroupRequiresConfirmation() {
        val c = controller()
        val locked = c.state.value.groups[1]
        assertEquals("卫视", locked.groupName)
        assertEquals("1234", locked.groupPassword)

        c.selectGroup(locked)
        assertEquals(locked.groupIndex, c.state.value.pendingGroup?.groupIndex)
        assertEquals(0, c.state.value.selectedGroupIndex, "密码未确认前不应切过去")

        c.onPasswordInput("wrong")
        c.confirmPassword()
        assertTrue(c.state.value.passwordError)
        assertEquals(0, c.state.value.selectedGroupIndex)

        c.onPasswordInput("1234")
        c.confirmPassword()
        assertFalse(c.state.value.passwordError)
        assertEquals(locked.groupIndex, c.state.value.selectedGroupIndex)
        assertEquals(null, c.state.value.pendingGroup)
    }

    @Test
    fun pickChannelPlaysFirstLineAndNextSourceCycles() {
        val c = controller()
        val item = c.state.value.groups[0].liveChannels!!.first { it.channelName == "CCTV1" }
        // 点频道直接播第一条线路，不弹线路选择框
        c.pickChannel(item)
        assertEquals("http://a/1.m3u8", c.state.value.playing.url)
        assertEquals(0, c.state.value.playing.sourceIndex)
        assertEquals(1L, c.state.value.playing.generation)

        // 线路按钮循环切到下一条
        c.nextSource()
        assertEquals("http://a/2.m3u8", c.state.value.playing.url)
        assertEquals(1, c.state.value.playing.sourceIndex)
        assertEquals(2L, c.state.value.playing.generation)

        // 到末尾回到第一条
        c.nextSource()
        assertEquals("http://a/1.m3u8", c.state.value.playing.url)
        assertEquals(0, c.state.value.playing.sourceIndex)
    }

    @Test
    fun playingAnotherChannelSyncsOpenEpg() {
        val c = controller()
        val channels = c.state.value.groups[0].liveChannels!!
        val cctv1 = channels.first { it.channelName == "CCTV1" }
        val cctv2 = channels.first { it.channelName == "CCTV2" }

        c.openEpg(cctv1)
        assertEquals("CCTV1", c.state.value.epg.channel?.channelName)
        assertTrue(c.state.value.epg.visible)

        // 切台时 EPG 面板同步到当前频道，避免出现「播 CCTV-2、节目单还停在 CCTV-1」
        c.pickChannel(cctv2)
        assertEquals("CCTV2", c.state.value.epg.channel?.channelName)
        assertEquals("CCTV2", c.state.value.playing.channel?.channelName)
    }

    @Test
    fun channelDrawerTogglesAndClosesOnPickOrFullscreenExit() {
        val c = controller()
        val item = c.state.value.groups[0].liveChannels!!.first { it.channelName == "CCTV1" }

        // 全屏态下可展开频道抽屉
        c.toggleChannelDrawer()
        assertTrue(c.state.value.channelDrawerOpen)
        c.toggleChannelDrawer()
        assertFalse(c.state.value.channelDrawerOpen)

        // 选台后自动收起抽屉，回到画面
        c.toggleChannelDrawer()
        assertTrue(c.state.value.channelDrawerOpen)
        c.pickChannel(item)
        assertFalse(c.state.value.channelDrawerOpen)
        assertEquals("CCTV1", c.state.value.playing.channel?.channelName)

        // 退出全屏时也收起抽屉
        c.toggleFullscreen()
        c.toggleChannelDrawer()
        assertTrue(c.state.value.channelDrawerOpen)
        c.exitFullscreen()
        assertFalse(c.state.value.fullscreen)
        assertFalse(c.state.value.channelDrawerOpen)
    }

    @Test
    fun replaySameChannelBumpsGeneration() {
        val c = controller()
        val item = c.state.value.groups[0].liveChannels!!.first { it.channelName == "CCTV2" }
        c.play(item, 0)
        c.play(item, 0)
        assertEquals(2L, c.state.value.playing.generation)
    }

    @Test
    fun favoritesPersistAndToggleView() {
        val c = controller()
        c.toggleFavorite("CCTV1")
        assertTrue("CCTV1" in c.state.value.favorites)

        c.toggleFavoritesOnly()
        assertTrue(c.state.value.favoritesOnly)
        assertEquals(-1, c.state.value.selectedGroupIndex)

        // 新控制器读同一份 KV，收藏应保留
        val c2 = controller()
        assertTrue("CCTV1" in c2.state.value.favorites)

        c2.toggleFavorite("CCTV1")
        assertFalse("CCTV1" in c2.state.value.favorites)
    }

    @Test
    fun blankUrlShowsMessage() {
        val c = controller()
        val item = LiveChannelItem().apply {
            channelName = "空频道"
            channelUrls = arrayListOf("")
        }
        c.play(item, 0)
        assertTrue(messages.any { it.contains("没有可播放地址") })
        assertTrue(c.state.value.playing.url.isEmpty())
    }
}
