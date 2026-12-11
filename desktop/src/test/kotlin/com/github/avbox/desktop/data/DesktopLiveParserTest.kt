package com.github.avbox.desktop.data

import com.google.gson.JsonParser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * `lives` 解析（与手机端 `ApiConfig.loadLives` 同一份数据契约）。
 *
 * 站点下发的形态有四种：字符串地址、数组、`{groups}`、`{channels}`；再加
 * `名称_密码` 分组约定与 `地址$线路名` 拆分，任何一条解析错都表现为
 * 「直播页空白 / 频道起播不了」，且不会抛异常，只能靠单测钉住。
 */
class DesktopLiveParserTest {

    private fun parse(json: String) = DesktopLiveParser.parse(JsonParser.parseString(json).asJsonObject)

    // ---- 四种形态 ----

    @Test
    fun livesAsStringBecomesRemoteUrl() {
        val result = parse("""{"lives":" http://example.com/live.txt "}""")
        assertEquals("http://example.com/live.txt", result.url)
        assertTrue(result.groups.isEmpty())
        assertEquals("", result.defaultEpg)
    }

    @Test
    fun livesAsArrayParsesGroups() {
        val result = parse(
            """
            {"lives":[{"group":"央视","channels":[{"name":"CCTV-1","urls":["http://l1.example.com/1.m3u8"]}]}]}
            """.trimIndent(),
        )
        assertEquals(1, result.groups.size)
        assertEquals("央视", result.groups[0].groupName)
        assertEquals("CCTV-1", result.groups[0].liveChannels?.single()?.channelName)
    }

    @Test
    fun objectFormReadsEpgAndUrl() {
        val result = parse(
            """
            {"lives":{"epg":"https://epg.example.com/e.xml","url":"http://example.com/live.txt",
                      "groups":[{"group":"央视","channels":[]}]}}
            """.trimIndent(),
        )
        assertEquals("https://epg.example.com/e.xml", result.defaultEpg)
        assertEquals("http://example.com/live.txt", result.url)
        assertEquals(1, result.groups.size)
    }

    @Test
    fun channelsOnlyBecomesSingleGroup() {
        val result = parse(
            """
            {"lives":{"channels":[{"name":"湖南卫视","urls":["http://l3.example.com/hn.m3u8"]}]}}
            """.trimIndent(),
        )
        assertEquals(1, result.groups.size)
        assertEquals("直播", result.groups[0].groupName)
        assertEquals("湖南卫视", result.groups[0].liveChannels?.single()?.channelName)
    }

    @Test
    fun missingLivesYieldsEmptyResult() {
        val result = parse("""{"sites":[]}""")
        assertTrue(result.groups.isEmpty())
        assertEquals("", result.url)
    }

    // ---- 分组名 / 密码 ----

    @Test
    fun groupNameSplitsPassword() {
        val result = parse(
            """
            {"lives":[{"group":"卫视_1234","channels":[]},{"group":"央视","channels":[]}]}
            """.trimIndent(),
        )
        assertEquals("卫视", result.groups[0].groupName)
        assertEquals("1234", result.groups[0].groupPassword)
        assertEquals("央视", result.groups[1].groupName)
        assertEquals("", result.groups[1].groupPassword)
    }

    @Test
    fun groupIndexIncrementsInOrder() {
        val result = parse(
            """
            {"lives":[{"channels":[]},{"group":"B","channels":[]},{"group":"C","channels":[]}]}
            """.trimIndent(),
        )
        assertEquals(listOf(0, 1, 2), result.groups.map { it.groupIndex })
    }

    // ---- 频道 ----

    @Test
    fun channelWithoutUrlsIsSkipped() {
        val result = parse(
            """
            {"lives":[{"group":"央视","channels":[
              {"name":"空频道","urls":[]},
              {"name":"CCTV-1","urls":["http://l1.example.com/1.m3u8"]}
            ]}]}
            """.trimIndent(),
        )
        val channels = result.groups[0].liveChannels.orEmpty()
        assertEquals(1, channels.size)
        assertEquals("CCTV-1", channels[0].channelName)
    }

    @Test
    fun sameNameChannelsMergeIntoOneWithAllUrls() {
        val result = parse(
            """
            {"lives":[{"group":"央视","channels":[
              {"name":"CCTV-1","urls":["http://l1.example.com/1.m3u8"]},
              {"name":"CCTV-1","urls":["http://l2.example.com/1.m3u8"]},
              {"name":"CCTV-2","urls":["http://l1.example.com/2.m3u8"]}
            ]}]}
            """.trimIndent(),
        )
        val channels = result.groups[0].liveChannels.orEmpty()
        assertEquals(2, channels.size, "同名频道应合并成一条")
        assertEquals(
            listOf("http://l1.example.com/1.m3u8", "http://l2.example.com/1.m3u8"),
            channels[0].channelUrls?.toList(),
        )
        assertEquals(channels[0].channelUrls?.size, channels[0].channelSourceNames?.size, "线路名数量要跟地址对齐")
        assertEquals(listOf(0, 1), channels.map { it.channelIndex })
        assertEquals(listOf(1, 2), channels.map { it.channelNum })
    }

    @Test
    fun urlSuffixBecomesSourceName() {
        val result = parse(
            """
            {"lives":[{"group":"央视","channels":[
              {"name":"CCTV-1","urls":["http://l1.example.com/1.m3u8${'$'}高清","http://l2.example.com/1.m3u8"]}
            ]}]}
            """.trimIndent(),
        )
        val channel = result.groups[0].liveChannels?.single()
        assertNotNull(channel)
        assertEquals(
            listOf("http://l1.example.com/1.m3u8", "http://l2.example.com/1.m3u8"),
            channel.channelUrls?.toList(),
            "`${'$'}` 后是展示名，不能留在地址里",
        )
        assertEquals(listOf("高清", "线路2"), channel.channelSourceNames?.toList())
    }

    @Test
    fun missingNameFallsBackToUrl() {
        val result = parse(
            """
            {"lives":[{"group":"央视","channels":[{"urls":["http://l1.example.com/1.m3u8"]}]}]}
            """.trimIndent(),
        )
        assertEquals("http://l1.example.com/1.m3u8", result.groups[0].liveChannels?.single()?.channelName)
    }

    @Test
    fun channelMetaFieldsAreCopied() {
        val result = parse(
            """
            {"lives":[{"group":"央视","channels":[{
              "name":"CCTV-1","urls":["http://l1.example.com/1.m3u8"],
              "logo":"https://logo.example.com/1.png","epg":"https://epg.example.com/1.xml",
              "ua":"ua-agent","referer":"https://ref.example.com/","click":"https://click.example.com/",
              "format":"hls","origin":"cctv","tvg-id":"cctv1","tvg-name":"CCTV1","parse":1
            }]}]}
            """.trimIndent(),
        )
        val channel = result.groups[0].liveChannels!!.single()
        assertEquals("https://logo.example.com/1.png", channel.channelLogo)
        assertEquals("https://epg.example.com/1.xml", channel.channelEpg)
        assertEquals("ua-agent", channel.channelUa)
        assertEquals("https://ref.example.com/", channel.channelReferer)
        assertEquals("https://click.example.com/", channel.channelClick)
        assertEquals("hls", channel.channelFormat)
        assertEquals("cctv", channel.channelOrigin)
        assertEquals("cctv1", channel.channelTvgId)
        assertEquals("CCTV1", channel.channelTvgName)
        assertEquals(1, channel.channelParse)
    }

    @Test
    fun catchupObjectAndStringBothAccepted() {
        // `${start}` 是站点回放地址模板，必须原样保留（不能被 Kotlin 模板吃掉）
        val startToken = "\${start}"
        val objectForm = parse(
            """
            {"lives":[{"group":"G","channels":[{
              "name":"A","urls":["http://a.example.com/1.m3u8"],
              "catchup":{"type":"append","source":"?start=$startToken"}
            }]}]}
            """.trimIndent(),
        ).groups[0].liveChannels!!.single()
        assertEquals("append", objectForm.channelCatchup!!.get("type").asString)
        assertEquals("?start=$startToken", objectForm.channelCatchup!!.get("source").asString)

        val stringForm = parse(
            """
            {"lives":[{"group":"G","channels":[{
              "name":"A","urls":["http://a.example.com/1.m3u8"],
              "catchup":"append","catchup-source":"?start=$startToken","catchup-replace":"/playback"
            }]}]}
            """.trimIndent(),
        ).groups[0].liveChannels!!.single()
        assertEquals("append", stringForm.channelCatchup!!.get("type").asString)
        assertEquals("?start=$startToken", stringForm.channelCatchup!!.get("source").asString)
        assertEquals("/playback", stringForm.channelCatchup!!.get("replace").asString)
    }

    // ---- header ----

    @Test
    fun unsendableHeaderIsDropped() {
        val result = parse(
            """
            {"lives":[{"group":"G","channels":[{
              "name":"A","urls":["http://a.example.com/1.m3u8"],
              "header":{"Referer":"https://ref.example.com/","中文头":"x","X-Bad":"值"}
            }]}]}
            """.trimIndent(),
        )
        val header = result.groups[0].liveChannels!!.single().channelHeader!!
        assertEquals(setOf("Referer"), header.keys, "非 ASCII 的头键/值既发不出去也会让服务器 400，必须过滤")
    }

    @Test
    fun headerAcceptsTabInValue() {
        val result = parse(
            """
            {"lives":[{"group":"G","channels":[{
              "name":"A","urls":["http://a.example.com/1.m3u8"],
              "header":{"X-Tab":"a\tb"}
            }]}]}
            """.trimIndent(),
        )
        assertEquals("a\tb", result.groups[0].liveChannels!!.single().channelHeader!!["X-Tab"])
    }

    // ---- lives 数组的「直播源定义」形态 ----

    @Test
    fun livesArrayWithUrlIsLiveSourceNotGroup() {
        val result = parse(
            """
            {"lives":[{"name":"Guovin","type":0,
              "url":"http://47.106.254.96:9120/d/home/iptv-api/output/result.m3u",
              "epg":"http://cdn.example.com/epg/?ch={name}&date={date}","timeout":10}]}
            """.trimIndent(),
        )
        assertTrue(result.groups.isEmpty(), "带 url 的元素是直播源定义，不能当空分组")
        val source = result.sources.single()
        assertEquals("Guovin", source.name)
        assertEquals("http://47.106.254.96:9120/d/home/iptv-api/output/result.m3u", source.url)
        assertEquals("http://cdn.example.com/epg/?ch={name}&date={date}", source.epg)
        assertEquals(0, source.type)
    }

    @Test
    fun livesArrayMixesSourcesAndInlineGroups() {
        val result = parse(
            """
            {"lives":[
              {"name":"远程","url":"http://example.com/live.m3u"},
              {"group":"内联","channels":[{"name":"A","urls":["http://a/1.m3u8"]}]}
            ]}
            """.trimIndent(),
        )
        assertEquals(1, result.sources.size)
        assertEquals(1, result.groups.size)
        assertEquals("内联", result.groups[0].groupName)
        assertEquals(1, result.groups[0].liveChannels!!.size)
    }

    @Test
    fun livesPrimitiveBecomesSingleSource() {
        val result = parse("""{"lives":"http://example.com/live.txt"}""")
        assertTrue(result.groups.isEmpty())
        assertEquals("http://example.com/live.txt", result.sources.single().url)
        assertEquals("http://example.com/live.txt", result.url)
    }

    @Test
    fun sourceKeepsUaAndReferer() {
        val result = parse(
            """
            {"lives":[{"name":"X","url":"http://example.com/live.m3u",
              "ua":"okhttp/3.15","referer":"https://ref.example.com/",
              "header":{"Referer":"https://h.example.com/"}}]}
            """.trimIndent(),
        )
        val source = result.sources.single()
        assertEquals("okhttp/3.15", source.ua)
        assertEquals("https://ref.example.com/", source.referer)
        assertEquals("https://h.example.com/", source.header["Referer"])
    }
}
