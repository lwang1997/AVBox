package com.github.avbox.desktop.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 远程直播列表解析（m3u / txt / json，纯字符串入参，不联网）。
 *
 * 站点下发的三种格式形态差异很大，分组名还带 `名称_密码` 约定；
 * 解析错的表现是「分组空 / 频道没地址 / 密码串进组名」，都很显眼但排查费时。
 */
class DesktopLiveListParserTest {

    // ---- m3u ----

    private val m3u = """
        #EXTM3U x-tvg-url="https://epg.example.com/e.xml"
        #EXTINF:-1 tvg-id="cctv1" tvg-name="CCTV1" tvg-logo="https://logo.example.com/1.png" group-title="央视",CCTV-1
        http://l1.example.com/cctv1.m3u8
        #EXTINF:-1 group-title="央视",CCTV-1
        http://l2.example.com/cctv1.m3u8
        #EXTINF:-1 group-title="卫视_1234",湖南卫视
        http://l3.example.com/hn.m3u8
    """.trimIndent()

    @Test
    fun m3uReadsDefaultEpg() {
        assertEquals("https://epg.example.com/e.xml", DesktopLiveListParser.parse(m3u).defaultEpg)
    }

    @Test
    fun m3uGroupsChannelsAndMergesSameName() {
        val groups = DesktopLiveListParser.parse(m3u).groups
        assertEquals(2, groups.size)
        val cctv = groups[0]
        assertEquals("央视", cctv.groupName)
        assertEquals(0, cctv.groupIndex)
        val channels = cctv.liveChannels.orEmpty()
        assertEquals(1, channels.size, "同名频道应合并成一条")
        assertEquals(listOf("http://l1.example.com/cctv1.m3u8", "http://l2.example.com/cctv1.m3u8"), channels[0].channelUrls?.toList())
        assertEquals("https://logo.example.com/1.png", channels[0].channelLogo)
        assertEquals("cctv1", channels[0].channelTvgId)
        assertEquals("CCTV1", channels[0].channelTvgName)
        assertEquals(0, channels[0].channelIndex)
        assertEquals(1, channels[0].channelNum)
    }

    @Test
    fun m3uSplitsGroupPassword() {
        val groups = DesktopLiveListParser.parse(m3u).groups
        assertEquals("卫视", groups[1].groupName)
        assertEquals("1234", groups[1].groupPassword)
    }

    /** `#EXTVLCOPT` 这类附加指令要跳过，且不能把频道名当成地址。 */
    @Test
    fun m3uSkipsExtraDirectives() {
        val text = """
            #EXTM3U
            #EXTINF:-1 group-title="A",频道
            #EXTVLCOPT:http-user-agent=Foo
            http://a.example.com/1.m3u8
        """.trimIndent()
        val channels = DesktopLiveListParser.parse(text).groups[0].liveChannels.orEmpty()
        assertEquals(1, channels.size)
        assertEquals(listOf("http://a.example.com/1.m3u8"), channels[0].channelUrls?.toList())
    }

    /** 没写 group-title 的条目归到默认分组。 */
    @Test
    fun m3uFallsBackToDefaultGroup() {
        val text = "#EXTM3U\n#EXTINF:-1,无分组频道\nhttp://a.example.com/1.m3u8\n"
        assertEquals("直播", DesktopLiveListParser.parse(text).groups[0].groupName)
    }

    /** EXTINF 后没有地址行的条目要丢弃，不能留下无地址频道。 */
    @Test
    fun m3uDropsChannelWithoutUrl() {
        val text = "#EXTM3U\n#EXTINF:-1,孤儿频道\n#EXTINF:-1,正常频道\nhttp://a.example.com/1.m3u8\n"
        val channels = DesktopLiveListParser.parse(text).groups[0].liveChannels.orEmpty()
        assertEquals(1, channels.size)
        assertEquals("正常频道", channels[0].channelName)
    }

    // ---- txt ----

    @Test
    fun txtReadsGroupsAndMultiUrl() {
        val text = """
            央视,#genre#
            CCTV-1,http://a.example.com/1#http://a.example.com/2
            CCTV-2,http://b.example.com/1
            卫视,#genre#
            湖南卫视,http://c.example.com/1
        """.trimIndent()
        val groups = DesktopLiveListParser.parse(text).groups
        assertEquals(2, groups.size)
        assertEquals(listOf("央视", "卫视"), groups.map { it.groupName })
        assertEquals(2, groups[0].liveChannels?.size)
        assertEquals(2, groups[0].liveChannels?.first()?.channelUrls?.size)
        assertEquals(1, groups[0].liveChannels?.first()?.channelNum)
        assertEquals(2, groups[0].liveChannels?.last()?.channelNum)
    }

    /** 没有 `#genre#` 头的 txt 全部归到默认分组；含非地址的行要跳过。 */
    @Test
    fun txtWithoutGenreUsesDefaultGroup() {
        val text = "频道A,http://a.example.com/1\n这是说明行\n频道B,不是地址\n"
        val groups = DesktopLiveListParser.parse(text).groups
        assertEquals(1, groups.size)
        assertEquals("直播", groups[0].groupName)
        assertEquals(listOf("频道A"), groups[0].liveChannels.orEmpty().map { it.channelName })
    }

    // ---- json ----

    @Test
    fun jsonLivesArrayParsed() {
        val text = """
            {"lives":[{"group":"央视","channels":[
              {"name":"CCTV-1","urls":["http://a.example.com/1${'$'}线路1","http://a.example.com/2"],"logo":"https://logo/1.png"}
            ]}]}
        """.trimIndent()
        val groups = DesktopLiveListParser.parse(text).groups
        assertEquals(1, groups.size)
        assertEquals("央视", groups[0].groupName)
        val channel = groups[0].liveChannels.orEmpty().single()
        assertEquals("CCTV-1", channel.channelName)
        assertEquals(listOf("http://a.example.com/1", "http://a.example.com/2"), channel.channelUrls?.toList())
        assertEquals(listOf("线路1", "线路2"), channel.channelSourceNames?.toList())
    }

    /** 裸 `{channels:[…]}` 形态：整体当作「直播」一个分组。 */
    @Test
    fun jsonBareChannelsWrappedAsDefaultGroup() {
        val text = """{"channels":[{"name":"频道A","urls":["http://a.example.com/1"]}]}"""
        val groups = DesktopLiveListParser.parse(text).groups
        assertEquals(1, groups.size)
        assertEquals("直播", groups[0].groupName)
        assertEquals("频道A", groups[0].liveChannels?.single()?.channelName)
    }

    @Test
    fun jsonGroupPasswordSplit() {
        val text = """{"lives":[{"group":"付费_8888","channels":[{"name":"A","urls":["http://a.example.com/1"]}]}]}"""
        val groups = DesktopLiveListParser.parse(text).groups
        assertEquals("付费", groups[0].groupName)
        assertEquals("8888", groups[0].groupPassword)
    }

    // ---- 兼容性 ----

    /** BOM 与空白：远程 txt 常见，不能因此判成空列表。 */
    @Test
    fun toleratesBomAndBlank() {
        val text = "\uFEFF  央视,#genre#\r\nCCTV-1,http://a.example.com/1\r\n"
        assertEquals(1, DesktopLiveListParser.parse(text).groups.size)
        assertTrue(DesktopLiveListParser.parse("   ").groups.isEmpty())
        assertTrue(DesktopLiveListParser.parse(null).groups.isEmpty())
    }

    /** 坏 JSON 要回落成 txt 解析，而不是返回空列表。 */
    @Test
    fun brokenJsonFallsBackToTxt() {
        val text = """
            {"lives": [ broken
            央视,#genre#
            CCTV-1,http://a.example.com/1
        """.trimIndent()
        val groups = DesktopLiveListParser.parse(text).groups
        assertEquals(1, groups.size)
        assertEquals("央视", groups[0].groupName)
        assertEquals(listOf("CCTV-1"), groups[0].liveChannels.orEmpty().map { it.channelName })
    }
}
