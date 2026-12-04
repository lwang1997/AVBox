package com.github.avbox.desktop.data

import com.github.avbox.osc.bean.AbsSortXml
import com.github.avbox.osc.bean.AbsXml
import com.github.avbox.osc.bean.Movie
import com.github.avbox.osc.bean.SourceBean
import com.github.avbox.osc.sourcedata.SourceJsonParser
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.net.Http
import com.google.gson.Gson
import com.google.gson.JsonObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Base64

/**
 * 桌面端的源访问客户端：只走 HTTP，不依赖 Spider 引擎。
 *
 * 与手机侧 `SortLoader` / `ListLoader` / `SearchLoader` / `DetailLoader` 的 `type=1/4` 分支
 * **逐参数对齐**（同一套 `ac/t/pg/ext/extend/f` 约定），差别只在于：
 *  - 手机端为了目录/XML 源引入了 Spider、xstream、体检、限时调用等机制，桌面端暂不覆盖；
 *  - 桌面端的 `type=3`（py 脚本源）走 [com.github.avbox.desktop.pyramid.PyProcessHost]，
 *    本类只负责 `type=1 / type=4` 这两类纯 HTTP 接口源。
 *
 * 返回 [Outcome] 而不是抛异常：调用方（Compose 页面）需要把失败原因显示出来。
 */
class DesktopSourceClient(private val gson: Gson = Gson()) {

    sealed interface Outcome<out T> {
        data class Ok<T>(val value: T) : Outcome<T>
        data class Err(val message: String) : Outcome<Nothing>
    }

    /** 桌面端支持的源类型（与 TVBox 约定一致）。 */
    fun supports(source: SourceBean): Boolean = source.type == 1 || source.type == 4

    fun unsupportedReason(source: SourceBean): String = when (source.type) {
        0 -> "XML 接口源（type=0）桌面端暂未支持（需要 xstream 解 XML）"
        3 -> "Python 脚本源（type=3）需要 py 适配器，桌面端暂未接入"
        else -> "未知源类型 type=" + source.type
    }

    /** 分类树 + 首页推荐位。 */
    suspend fun sorts(source: SourceBean): Outcome<AbsSortXml> = withContext(Dispatchers.IO) {
        if (!supports(source)) return@withContext Outcome.Err(unsupportedReason(source))
        try {
            val body = if (source.type == 4) {
                Http.get(api(source)) {
                    headers(source.header.orEmpty())
                    params("filter", "true")
                    val extend = SourceJsonParser.extendParam(source)
                    if (extend.isNotEmpty()) params("extend", extend)
                }
            } else {
                Http.get(api(source)) { headers(source.header.orEmpty()) }
            }
            val parsed = SourceJsonParser.parseSort(gson, body)
                ?: return@withContext Outcome.Err("分类解析失败（响应 " + body.length + " 字节）")
            // 首页推荐位（`list` 字段）如果没随分类一起下发，就不再额外请求，交给「分类页」承担
            Outcome.Ok(parsed)
        } catch (t: Throwable) {
            AppLog.e("desktop sorts failed " + source.key + ": " + t.message)
            Outcome.Err(t.message ?: t.javaClass.simpleName)
        }
    }

    /** 分类列表。 */
    suspend fun category(
        source: SourceBean,
        sortId: String,
        page: Int,
        filterSelect: Map<String, String> = emptyMap(),
    ): Outcome<AbsXml?> = withContext(Dispatchers.IO) {
        if (!supports(source)) return@withContext Outcome.Err(unsupportedReason(source))
        try {
            val body = Http.get(api(source)) {
                headers(source.header.orEmpty())
                params("ac", "detail")
                params("t", sortId)
                params("pg", page.toString())
                if (source.type == 4) {
                    params("filter", "true")
                    params("ext", base64Json(filterSelect))
                } else {
                    params(filterSelect)
                    if (filterSelect.isNotEmpty()) params("f", json(filterSelect))
                }
                val extend = SourceJsonParser.extendParam(source)
                if (extend.isNotEmpty()) params("extend", extend)
            }
            val parsed = SourceJsonParser.parseList(gson, body)
            parsed?.let { SourceJsonParser.normalizeUrls(it, source.key) }
            Outcome.Ok(parsed)
        } catch (t: Throwable) {
            AppLog.e("desktop category failed " + source.key + " t=" + sortId + " pg=" + page + ": " + t.message)
            Outcome.Err(t.message ?: t.javaClass.simpleName)
        }
    }

    /** 搜索（单源）。 */
    suspend fun search(source: SourceBean, wd: String, page: Int? = null): Outcome<AbsXml?> =
        withContext(Dispatchers.IO) {
            if (!supports(source)) return@withContext Outcome.Err(unsupportedReason(source))
            try {
                val body = Http.get(api(source)) {
                    headers(source.header.orEmpty())
                    params("ac", "detail")
                    params("wd", wd)
                    if (page != null) params("pg", page.toString())
                    if (source.type == 4) params("quick", "false")
                    val extend = SourceJsonParser.extendParam(source)
                    if (extend.isNotEmpty()) params("extend", extend)
                }
                val parsed = SourceJsonParser.parseList(gson, body)
                parsed?.let { SourceJsonParser.normalizeUrls(it, source.key) }
                Outcome.Ok(parsed)
            } catch (t: Throwable) {
                AppLog.i("desktop search failed " + source.key + ": " + t.message)
                Outcome.Err(t.message ?: t.javaClass.simpleName)
            }
        }

    /** 详情（含剧集线路）。 */
    suspend fun detail(source: SourceBean, id: String): Outcome<Movie.Video?> = withContext(Dispatchers.IO) {
        if (!supports(source)) return@withContext Outcome.Err(unsupportedReason(source))
        try {
            val body = Http.get(api(source)) {
                headers(source.header.orEmpty())
                params("ac", "detail")
                params("ids", id)
                val extend = SourceJsonParser.extendParam(source)
                if (extend.isNotEmpty()) params("extend", extend)
            }
            val parsed = SourceJsonParser.parseList(gson, body)
            if (parsed == null) {
                Outcome.Err("详情解析失败（响应 " + body.length + " 字节）")
            } else {
                SourceJsonParser.normalizeUrls(parsed, source.key)
                val video = parsed.movie?.videoList?.firstOrNull()
                if (video == null) Outcome.Err("详情为空") else Outcome.Ok(video)
            }
        } catch (t: Throwable) {
            AppLog.e("desktop detail failed " + source.key + " id=" + id + ": " + t.message)
            Outcome.Err(t.message ?: t.javaClass.simpleName)
        }
    }

    // ------------------------------------------------------------------

    private fun api(source: SourceBean): String =
        requireNotNull(source.api?.takeIf { it.isNotEmpty() }) { "源 " + source.key + " 未配置 api" }

    private fun base64Json(map: Map<String, String>): String {
        val text = if (map.isEmpty()) "{}" else json(map)
        return Base64.getEncoder().encodeToString(text.toByteArray(Charsets.UTF_8))
    }

    private fun json(map: Map<String, String>): String {
        val obj = JsonObject()
        map.forEach { (k, v) -> obj.addProperty(k, v) }
        return gson.toJson(obj)
    }
}
