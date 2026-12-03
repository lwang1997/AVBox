package com.github.avbox.osc.util

import com.google.gson.JsonParser

/** 首轮响应里是否带可用分类。纯字符串判定，供站点健康探测与单测共用。 */
object SourceBodyCheck {

    private val XML_TY = Regex("<ty[\\s>]", RegexOption.IGNORE_CASE)

    /** JSON：class 里至少一项同时含 type_id 与 type_name（与 SourceResultParser.sortJson 口径一致）。 */
    fun hasJsonClasses(body: String?): Boolean {
        if (body.isNullOrBlank()) return false
        return try {
            val obj = JsonParser.parseString(body).asJsonObject
            val arr = obj.getAsJsonArray("class") ?: return false
            arr.any { el ->
                el.isJsonObject && el.asJsonObject.let { it.has("type_id") && it.has("type_name") }
            }
        } catch (t: Throwable) {
            false
        }
    }

    /** 搜索结果里是否有影片：JSON 看 list/data.list 非空，XML 看 <video> 标签。 */
    fun hasVideoResults(body: String?): Boolean {
        if (body.isNullOrBlank()) return false
        val text = body.trim()
        if (text.startsWith("<")) return text.contains("<video", ignoreCase = true)
        return try {
            val obj = JsonParser.parseString(text).asJsonObject
            val list = obj.getAsJsonArray("list")
                ?: obj.getAsJsonObject("data")?.getAsJsonArray("list")
            list != null && list.size() > 0
        } catch (t: Throwable) {
            false
        }
    }

    /** XML：<class> 下至少一个 <ty> 子节点（TVBox 的 ty id/name 即分类）。 */
    fun hasXmlClasses(body: String?): Boolean {
        if (body.isNullOrBlank()) return false
        if (!body.contains("<class", ignoreCase = true)) return false
        return XML_TY.containsMatchIn(body)
    }
}
