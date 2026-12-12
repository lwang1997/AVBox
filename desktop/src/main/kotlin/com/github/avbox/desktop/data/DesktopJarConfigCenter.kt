package com.github.avbox.desktop.data

import com.github.avbox.osc.bean.SourceBean
import com.github.avbox.osc.util.AppLog
import com.github.catvod.crawler.Spider
import com.google.gson.JsonParser
import java.util.HashMap

/**
 * 桌面端「配置 • 中心」：jar 里 `com.github.catvod.spider.Config`（api=`csp_Config`）。
 *
 * 桌面端**不重写**设置项的行为：
 *  - 分类与设置项列表问 jar 的 `homeContent` / `categoryContent`（纯 JSON）；
 *  - 点某一项直接调 jar 的 `detailContent(listOf(id))`，jar 自己弹 Android 对话框
 *    （单选/多选/输入框/二维码登录），对话框由桌面端的迷你 Android View 运行时渲染，
 *    用户点完回调的还是 jar 自己的监听器 —— 包括写 `config.json`、清凭证、重启提示。
 *
 * 所以本类只做「取数据 + 转发点击」，不持有任何设置项映射表。
 */
class DesktopJarConfigCenter(
    private val client: DesktopSourceClient,
    private val site: SourceBean,
) {

    data class Category(val id: String, val name: String)

    data class Item(val id: String, val name: String, val remark: String, val pic: String)

    private var spider: Spider? = null

    private fun spider(): Spider? {
        spider?.let { return it }
        val created = client.jarSpider(site) ?: return null
        spider = created
        return created
    }

    fun categories(): List<Category> {
        val body = runCatching { spider()?.homeContent(true) }.getOrNull()
        if (body.isNullOrBlank()) return emptyList()
        return runCatching {
            val root = JsonParser.parseString(body).asJsonObject
            root.getAsJsonArray("class")?.mapNotNull { element ->
                val obj = element.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
                val id = obj.string("type_id")
                val name = obj.string("type_name")
                if (id.isEmpty()) null else Category(id, name.ifEmpty { id })
            }.orEmpty()
        }.getOrElse {
            AppLog.e("echo-desktop config center categories failed: " + it.message)
            emptyList()
        }
    }

    fun items(tid: String): List<Item> {
        val body = runCatching {
            spider()?.categoryContent(tid, "1", true, HashMap())
        }.getOrNull()
        if (body.isNullOrBlank()) return emptyList()
        return runCatching {
            val root = JsonParser.parseString(body).asJsonObject
            root.getAsJsonArray("list")?.mapNotNull { element ->
                val obj = element.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
                val id = obj.string("vod_id")
                if (id.isEmpty()) null else Item(
                    id = id,
                    name = obj.string("vod_name"),
                    remark = obj.string("vod_remarks"),
                    pic = obj.string("vod_pic"),
                )
            }.orEmpty()
        }.getOrElse {
            AppLog.e("echo-desktop config center items failed tid=" + tid + " " + it.message)
            emptyList()
        }
    }

    /**
     * 交给 jar：`Config.detailContent` 内部会按设置项 ID 弹对应的 Android 对话框。
     * 返回 false 只表示 jar 没拿到（jar 没加载成功）；弹窗内容与结果完全由 jar 决定。
     */
    fun openItem(id: String): Boolean {
        val current = spider() ?: return false
        return runCatching {
            current.detailContent(listOf(id))
            true
        }.getOrElse {
            AppLog.e("echo-desktop config center open " + id + " failed: " + it.message)
            false
        }
    }
}

private fun com.google.gson.JsonObject.string(name: String): String {
    val element = get(name) ?: return ""
    return if (element.isJsonPrimitive) element.asString else ""
}
