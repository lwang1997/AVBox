package com.github.avbox.desktop.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * type=0 XML 源的 DOM 解析（纯字符串入参，不联网）。
 *
 * 这是桌面端唯一自己手写的 XML 映射（手机端走 XStream），
 * 空标签、缺 `<dl>`、属性大小写都是真实站点出现过的形态。
 */
class DesktopXmlSourceParserTest {

    private fun rss(list: String, classes: String = """<class><ty id="1">电影</ty><ty id="2">电视剧</ty></class>""") =
        """<?xml version="1.0" encoding="UTF-8"?><rss version="5.1">$classes$list</rss>"""

    private val oneVideo = """
        <list page="1" pagecount="10" pagesize="20" recordcount="200">
          <video>
            <id>1001</id>
            <tid>1</tid>
            <name>测试影片</name>
            <pic>https://img.example.com/a.jpg</pic>
            <year>2024</year>
            <state></state>
            <note>HD</note>
            <des>简介文本</des>
            <dl>
              <dd flag="m3u8">第1集${'$'}https://v.example.com/1.m3u8#第2集${'$'}https://v.example.com/2.m3u8</dd>
            </dl>
          </video>
        </list>
    """.trimIndent()

    // ---- parseSort ----

    @Test
    fun parseSortReadsClassesAndList() {
        val result = assertNotNull(DesktopXmlSourceParser.parseSort(rss(oneVideo)))
        val sorts = assertNotNull(result.classes?.sortList)
        assertEquals(2, sorts.size)
        assertEquals("1", sorts[0].id)
        assertEquals("电影", sorts[0].name)
        assertEquals(0, sorts[0].sort)
        assertEquals(1, sorts[1].sort)

        val movie = assertNotNull(result.list)
        assertEquals(1, movie.page)
        assertEquals(10, movie.pagecount)
        assertEquals(20, movie.pagesize)
        assertEquals(200, movie.recordcount)
        assertEquals(1, movie.videoList?.size)
    }

    @Test
    fun parseSortToleratesMissingIdAttribute() {
        val xml = rss(oneVideo, """<class><ty>无ID分类</ty></class>""")
        val sorts = assertNotNull(DesktopXmlSourceParser.parseSort(xml)?.classes?.sortList)
        assertEquals(1, sorts.size)
        assertNull(sorts[0].id)
        assertEquals("无ID分类", sorts[0].name)
    }

    /** 分类与列表都空时报失败，让调用方给出明确错误而不是空白页。 */
    @Test
    fun parseSortFailsWhenEverythingEmpty() {
        assertNull(DesktopXmlSourceParser.parseSort("""<?xml version="1.0"?><rss><class></class></rss>"""))
        assertNull(DesktopXmlSourceParser.parseSort("not xml at all"))
        assertNull(DesktopXmlSourceParser.parseSort(""))
        assertNull(DesktopXmlSourceParser.parseSort(null))
    }

    // ---- parseList ----

    @Test
    fun parseListMapsVideoFields() {
        val movie = assertNotNull(DesktopXmlSourceParser.parseList(rss(oneVideo))?.movie)
        val video = assertNotNull(movie.videoList?.first())
        assertEquals("1001", video.id)
        assertEquals(1, video.tid)
        assertEquals("测试影片", video.name)
        assertEquals("https://img.example.com/a.jpg", video.pic)
        assertEquals(2024, video.year)
        assertEquals("HD", video.note)
        assertEquals("简介文本", video.des)
        // 空标签必须解析成 null，不能变成空字符串
        assertNull(video.state)
        assertNull(video.actor)
    }

    @Test
    fun parseListReadsEpisodeFlags() {
        val movie = assertNotNull(DesktopXmlSourceParser.parseList(rss(oneVideo))?.movie)
        val infos = assertNotNull(movie.videoList?.first()?.urlBean?.infoList)
        assertEquals(1, infos.size)
        assertEquals("m3u8", infos[0].flag)
        val urls = assertNotNull(infos[0].urls)
        assertTrue(urls.contains("第1集\$https://v.example.com/1.m3u8"))
        assertTrue(urls.contains("#第2集\$"))
    }

    @Test
    fun parseListAcceptsBareListRoot() {
        val xml = """<list page="2" pagecount="3"><video><id>1</id><name>A</name></video></list>"""
        val movie = assertNotNull(DesktopXmlSourceParser.parseList(xml)?.movie)
        assertEquals(2, movie.page)
        assertEquals("A", movie.videoList?.first()?.name)
    }

    @Test
    fun parseListFailsWithoutVideos() {
        assertNull(DesktopXmlSourceParser.parseList(rss("<list page=\"1\"></list>")))
        assertNull(DesktopXmlSourceParser.parseList("<rss></rss>"))
        assertNull(DesktopXmlSourceParser.parseList(null))
    }

    /** 没有 `<dl>` 的条目（部分站点列表页不下发剧集）不能丢条目。 */
    @Test
    fun videoWithoutDlKeepsEntry() {
        val xml = rss("""<list page="1"><video><id>7</id><name>无剧集</name></video></list>""")
        val videos = assertNotNull(DesktopXmlSourceParser.parseList(xml)?.movie?.videoList)
        assertEquals(1, videos.size)
        assertNull(videos[0].urlBean)
    }
}
