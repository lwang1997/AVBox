package com.github.avbox.desktop.data

import com.github.avbox.osc.bean.AbsSortXml
import com.github.avbox.osc.bean.AbsXml
import com.github.avbox.osc.bean.Movie
import com.github.avbox.osc.bean.MovieSort
import com.github.avbox.osc.util.AppLog
import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.StringReader
import java.util.ArrayList
import javax.xml.parsers.DocumentBuilderFactory

/**
 * type=0 XML 接口源的解析器。
 *
 * TVBox XML 契约（与手机端 `SourceResultParser` 的 XStream 结果等价）：
 * ```
 * <rss>
 *   <class><ty id="1">电影</ty>…</class>
 *   <list page="1" pagecount="10" ...>
 *     <video>
 *       <id>…</id><name>…</name><pic>…</pic>
 *       <dl><dd flag="m3u8">第1集$url#第2集$url</dd></dl>
 *     </video>
 *   </list>
 * </rss>
 * ```
 * 这里用 DOM 手工映射而不是 XStream：桌面跑在 JDK 21 上，避免反射/模块访问限制。
 * 空 `<year></year>`、`<state></state>` 等手机端要打补丁的写法在这里天然安全。
 */
object DesktopXmlSourceParser {

    fun parseSort(xml: String?): AbsSortXml? {
        val root = parseRoot(xml) ?: return null
        val result = AbsSortXml()
        val classElement = root.firstChild("class")
            ?: (root.getElementsByTagName("class").item(0) as? Element)
        if (classElement != null) {
            val sortList = ArrayList<MovieSort.SortData>()
            for (ty in classElement.children("ty")) {
                val data = MovieSort.SortData(
                    ty.getAttribute("id").ifBlank { null },
                    ty.textContent?.trim()?.takeIf { it.isNotEmpty() },
                )
                data.sort = sortList.size
                sortList.add(data)
            }
            val sort = MovieSort()
            sort.sortList = sortList
            result.classes = sort
        }
        result.list = parseMovie(listElement(root))
        // 分类与列表都没解析出来时按失败处理，交给调用方报错
        if (result.classes?.sortList.isNullOrEmpty() && result.list?.videoList.isNullOrEmpty()) return null
        return result
    }

    fun parseList(xml: String?): AbsXml? {
        val root = parseRoot(xml) ?: return null
        val data = AbsXml()
        data.movie = parseMovie(listElement(root))
        if (data.movie?.videoList.isNullOrEmpty()) return null
        return data
    }

    // ------------------------------------------------------------------

    private fun listElement(root: Element): Element? =
        if (root.tagName.equals("list", true)) root else root.firstChild("list")

    private fun parseMovie(list: Element?): Movie? {
        val element = list ?: return null
        val movie = Movie()
        movie.page = element.getAttribute("page").toIntOrNull() ?: 0
        movie.pagecount = element.getAttribute("pagecount").toIntOrNull() ?: 0
        movie.pagesize = element.getAttribute("pagesize").toIntOrNull() ?: 0
        movie.recordcount = element.getAttribute("recordcount").toIntOrNull() ?: 0
        val videos = ArrayList<Movie.Video>()
        for (videoElement in element.children("video")) {
            videos.add(parseVideo(videoElement))
        }
        movie.videoList = videos
        return movie
    }

    private fun parseVideo(element: Element): Movie.Video = Movie.Video().apply {
        last = element.childText("last")
        id = element.childText("id")
        tid = element.childText("tid")?.toIntOrNull() ?: 0
        name = element.childText("name")
        type = element.childText("type")
        en = element.childText("en")
        pic = element.childText("pic")
        lang = element.childText("lang")
        area = element.childText("area")
        year = element.childText("year")?.toIntOrNull() ?: 0
        state = element.childText("state")
        note = element.childText("note")
        actor = element.childText("actor")
        director = element.childText("director")
        des = element.childText("des")
        tag = element.childText("tag")
        action = element.childText("action")
        player = element.childText("player")
        urlBean = parseDl(element.firstChild("dl"))
    }

    private fun parseDl(dl: Element?): Movie.Video.UrlBean? {
        if (dl == null) return null
        val infos = ArrayList<Movie.Video.UrlBean.UrlInfo>()
        for (dd in dl.children("dd")) {
            val info = Movie.Video.UrlBean.UrlInfo()
            info.flag = dd.getAttribute("flag").ifBlank { null }
            info.urls = dd.textContent?.trim()?.takeIf { it.isNotEmpty() }
            infos.add(info)
        }
        if (infos.isEmpty()) return null
        return Movie.Video.UrlBean().apply { infoList = infos }
    }

    // ------------------------------------------------------------------

    private fun parseRoot(xml: String?): Element? {
        if (xml.isNullOrBlank()) return null
        val doc: Document = runCatching {
            val factory = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = false
                // 只解析本地字符串：关闭外部实体，避免 XXE
                runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
                runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
                runCatching { setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
            }
            factory.newDocumentBuilder().parse(InputSource(StringReader(xml)))
        }.onFailure {
            AppLog.i("desktop xml parse fail: " + it.message)
        }.getOrNull() ?: return null
        return doc.documentElement
    }

    private fun Element.children(tag: String): List<Element> {
        val out = ArrayList<Element>()
        val nodes = childNodes
        for (i in 0 until nodes.length) {
            val node = nodes.item(i)
            if (node.nodeType == Node.ELEMENT_NODE) {
                val element = node as Element
                if (element.tagName.equals(tag, true)) out.add(element)
            }
        }
        return out
    }

    private fun Element.firstChild(tag: String): Element? {
        val nodes = childNodes
        for (i in 0 until nodes.length) {
            val node = nodes.item(i)
            if (node.nodeType == Node.ELEMENT_NODE) {
                val element = node as Element
                if (element.tagName.equals(tag, true)) return element
            }
        }
        return null
    }

    private fun Element.childText(tag: String): String? =
        firstChild(tag)?.textContent?.trim()?.takeIf { it.isNotEmpty() }
}
