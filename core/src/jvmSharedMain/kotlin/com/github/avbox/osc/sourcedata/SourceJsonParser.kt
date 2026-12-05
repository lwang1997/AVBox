package com.github.avbox.osc.sourcedata

import com.github.avbox.osc.bean.AbsJson
import com.github.avbox.osc.bean.AbsSortJson
import com.github.avbox.osc.bean.AbsSortXml
import com.github.avbox.osc.bean.AbsXml
import com.github.avbox.osc.bean.Movie
import com.github.avbox.osc.bean.MovieSort
import com.github.avbox.osc.bean.SourceBean
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.RegexUtils
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.reflect.TypeToken
import java.util.ArrayList
import java.util.LinkedHashMap

/**
 * TVBox 系 `type=1 / type=4`（JSON 接口源）响应的**纯解析**实现。
 *
 * 从 app 侧 `SourceResultParser` / `SourceHelper.absXml` 抽出的无平台依赖部分：
 * 只负责「JSON 文本 → [AbsSortXml] / [AbsXml]」，不碰 channel 推送、不做 push/thunder 后处理，
 * 这些仍留在各平台侧（Android 由 `SourceResultParser` 补，桌面端不需要）。
 *
 * 抽到 `:core` 的好处：桌面端不需要复制一份解析逻辑，两端的分类/筛选/剧集拆解完全一致。
 */
object SourceJsonParser {

    /** 分类树 + 推荐位（`homeContent` / `?filter=true` 的响应）。 */
    fun parseSort(gson: Gson, json: String?): AbsSortXml? {
        if (json.isNullOrBlank()) return AbsSortJson().toAbsSortXml()
        return try {
            val obj = JsonParser.parseString(json).asJsonObject
            val sortJson = gson.fromJson<AbsSortJson>(obj, object : TypeToken<AbsSortJson>() {}.type)
            val data = sortJson.toAbsSortXml()
            applyFilters(obj, data)
            data
        } catch (t: Throwable) {
            // 不能静默吞：解析失败是「切站点就报错」的直接原因，必须留下可定位的原因
            AppLog.e("parseSort failed: " + t.javaClass.simpleName + ": " + t.message
                + " | head=" + json.take(200))
            null
        }
    }

    /** 列表 / 搜索 / 详情共用的响应体（`{"page":1,"pagecount":2,"list":[...]}`）。 */
    fun parseList(gson: Gson, json: String?): AbsXml? {
        if (json.isNullOrBlank()) return null
        return try {
            val absJson = gson.fromJson<AbsJson>(json, object : TypeToken<AbsJson>() {}.type)
                ?: return null
            absJson.toAbsXml()
        } catch (t: Throwable) {
            AppLog.e("parseList failed: " + t.javaClass.simpleName + ": " + t.message
                + " | head=" + json.take(200))
            null
        }
    }

    /**
     * 把 `urls` 字段（`线路1$url1#线路2$url2` 的拼接串）拆成 [Movie.Video.UrlBean.UrlInfo.beanList]，
     * 并给每个 video 打上 sourceKey。Android 侧原来在 `SourceHelper.absXml` 里做，行为逐字一致。
     */
    fun normalizeUrls(data: AbsXml, sourceKey: String?, searchToken: String? = "") {
        data.sourceKey = sourceKey
        data.searchToken = searchToken
        val videoList = data.movie?.videoList ?: return
        for (video in videoList) {
            val infoList = video.urlBean?.infoList
            if (infoList != null) {
                for (urlInfo in infoList) {
                    val urls = urlInfo.urls ?: continue
                    val parts = if (urls.contains("#")) RegexUtils.getPattern("#").split(urls) else arrayOf(urls)
                    val beans = ArrayList<Movie.Video.UrlBean.UrlInfo.InfoBean>()
                    for (part in parts) {
                        val pair = part.split(Regex("\\$"), 2)
                        if (pair.isEmpty()) continue
                        if (pair.size >= 2) {
                            beans.add(Movie.Video.UrlBean.UrlInfo.InfoBean(pair[0], pair[1]))
                        } else {
                            beans.add(Movie.Video.UrlBean.UrlInfo.InfoBean((beans.size + 1).toString(), pair[0]))
                        }
                    }
                    urlInfo.beanList = beans
                }
            }
            video.sourceKey = sourceKey
        }
    }

    /**
     * `type=4` 的 `extend` 参数：配置里的 `ext` 通常是内联 JSON（如 `{"token":"..."}`），
     * 直接原样作为 query 值发出；只有 `ext` 是 http 地址时才需要先把它抓下来（本端暂不展开）。
     */
    fun extendParam(source: SourceBean): String {
        val ext = source.ext.orEmpty()
        if (ext.isEmpty()) return ""
        return if (ext.startsWith("http")) "" else ext
    }

    private fun applyFilters(obj: JsonObject, data: AbsSortXml) {
        if (!obj.has("filters")) return
        try {
            val sortFilters = LinkedHashMap<String?, ArrayList<MovieSort.SortFilter>>()
            val filters = obj.getAsJsonObject("filters")
            for (key in filters.keySet()) {
                val list = ArrayList<MovieSort.SortFilter>()
                val one = filters.get(key)
                if (one.isJsonObject) {
                    list.add(sortFilter(one.asJsonObject))
                } else if (one.isJsonArray) {
                    for (ele in one.asJsonArray) {
                        if (ele.isJsonObject) list.add(sortFilter(ele.asJsonObject))
                    }
                }
                sortFilters[key] = list
            }
            for (sort in data.classes?.sortList.orEmpty()) {
                sortFilters[sort.id]?.let { sort.filters = it }
            }
        } catch (_: Throwable) {
            // 筛选解析失败不影响分类展示
        }
    }

    private fun sortFilter(obj: JsonObject): MovieSort.SortFilter {
        val filter = MovieSort.SortFilter()
        filter.key = obj.get("key")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
        filter.name = obj.get("name")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
        val values = LinkedHashMap<String, String>()
        val kv = obj.get("value")?.takeIf { it.isJsonArray }?.asJsonArray
        if (kv != null) {
            for (ele in kv) {
                if (!ele.isJsonObject) continue
                val item = ele.asJsonObject
                val v = item.get("v")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
                val n = item.get("n")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()
                values[v] = n
            }
        }
        filter.values = values
        return filter
    }
}
