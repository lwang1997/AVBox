package com.github.avbox.desktop.danmaku

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 5266 替代服务返回给 jar 的 XML 格式。
 *
 * 这是与 spider.jar 的硬契约（反编译 `Danmu.getDanmuFrom5266` 所得）：
 * 1. 文本里必须出现 `<d` 与 `</d>`，否则 jar 认为没取到；
 * 2. 必须带 `<?xml ...?>` 声明——`formatDanmuUrl2` 只有见到这个前缀才原样放行，
 *    否则会把内容当成地址再请求一次 `/danmu/get`。
 */
class DesktopDanmu5266XmlTest {

    @Test
    fun `标准 comment JSON 转成带声明的 B 站 XML`() {
        val json = """
            {"count":2,"comments":[
              {"cid":1,"p":"0.00,1,16777215,[qq]","m":"第一条"},
              {"cid":2,"p":"12.34,5,255,[youku]","m":"第二条"}
            ]}
        """.trimIndent()
        val xml = DesktopDanmaku.commentToXml(json)
        assertTrue(xml != null, "应能转换")
        assertTrue(xml!!.startsWith("<?xml version=\"1.0\" encoding=\"UTF-8\"?>"), "缺 XML 声明会被 jar 二次转地址")
        assertTrue(xml.contains("""<d p="0.00,1,16777215,[qq]">第一条</d>"""))
        assertTrue(xml.contains("""<d p="12.34,5,255,[youku]">第二条</d>"""))
        assertTrue(xml.contains("<i>") && xml.contains("</i>"))
        // 转出来的 XML 自己还要能解析回条目
        assertEquals(2, DesktopDanmaku.parseForTest(xml).size)
    }

    @Test
    fun `文本里的 XML 特殊字符要转义`() {
        val json = """{"comments":[{"p":"1.00,1,16777215,[qq]","m":"a & b < c > d"}]}"""
        val xml = DesktopDanmaku.commentToXml(json)!!
        assertTrue(xml.contains("a &amp; b &lt; c &gt; d"), "特殊字符没转义会污染 XML")
        assertEquals("a & b < c > d", DesktopDanmaku.parseForTest(xml).first().text)
    }

    @Test
    fun `空评论与非法 JSON 返回 null`() {
        assertNull(DesktopDanmaku.commentToXml("""{"count":0,"comments":[]}"""))
        assertNull(DesktopDanmaku.commentToXml("not json"))
        assertNull(DesktopDanmaku.commentToXml("""{"foo":1}"""))
    }

    @Test
    fun `平台名从集标题的方括号标签取`() {
        val body = """
            {"animes":[{"episodes":[
              {"episodeId":"10002","episodeTitle":"【bilibili1】 疯狂动物城2(2025)"},
              {"episodeId":"10009","episodeTitle":"【qq】 疯狂动物城2(2025)"}
            ]}]}
        """.trimIndent()
        val out = DesktopDanmaku.episodesToPlatformJson(body, "http://danmu.example")
        assertTrue(out.contains("\"bilibili1\":"), "应按平台分组：$out")
        assertTrue(out.contains("\"qq\":"), "应按平台分组：$out")
        assertTrue(out.contains("\"vod_name\":"), "Danmaku(Map) 要读 vod_name：$out")
        // jar 会 Integer.parseInt(count)，必须是数字串
        assertTrue(out.contains("\"count\":\"0\""), "count 必须是数字串：$out")
    }
}
