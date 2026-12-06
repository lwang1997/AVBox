package com.github.avbox.desktop.data

import com.github.avbox.desktop.jarhost.DesktopJarSpiderLoader
import com.github.avbox.osc.bean.AbsSortXml
import com.github.avbox.osc.bean.AbsXml
import com.github.avbox.osc.bean.Movie
import com.github.avbox.osc.bean.SourceBean
import com.github.avbox.osc.sourcedata.SourceJsonParser
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.DefaultConfig
import com.github.avbox.osc.net.HttpClients
import com.github.avbox.osc.util.net.Http
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.util.Base64
import java.util.concurrent.TimeUnit

/**
 * 桌面端的源访问客户端。
 *
 * 与手机侧 `SortLoader` / `ListLoader` / `SearchLoader` / `DetailLoader` 的 `type=1/4` 分支
 * **逐参数对齐**（同一套 `ac/t/pg/ext/extend/f` 约定），差别只在于：
 *  - 手机端为了目录/XML 源引入了 Spider、xstream、体检、限时调用等机制，桌面端暂不覆盖；
 *  - `type=3` 动态 jar 由 [DesktopJarSpiderLoader] 在 JVM 内加载（dex2jar），
 *    只适用于纯 HTTP + JSON 的爬虫；依赖 WebView/Android UI 的 jar 仍会返回明确错误。
 *
 * 返回 [Outcome] 而不是抛异常：调用方（Compose 页面）需要把失败原因显示出来。
 */
class DesktopSourceClient(
    private val gson: Gson = Gson(),
    /** 配置顶层的全局 `spider` jar；站点自身没配 jar 时用它。 */
    private val globalJar: () -> String = { "" },
) {

    private val jarLoader = DesktopJarSpiderLoader()

    /**
     * 站点交互专用短超时通道：从默认 client 派生（保留代理/DNS/SSL 行为），
     * connect 8s / read 15s —— 个别源宕机时切换站点不必等满 30s 才报错。
     */
    private val siteClient: OkHttpClient by lazy {
        (HttpClients.defaultClient ?: OkHttpClient())
            .newBuilder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    sealed interface Outcome<out T> {
        data class Ok<T>(val value: T) : Outcome<T>
        data class Err(val message: String) : Outcome<Nothing>
    }

    /** 桌面端支持的源类型（与 TVBox 约定一致）。 */
    fun supports(source: SourceBean): Boolean =
        source.type == 1 || source.type == 4 ||
            (source.type == 3 && jarLoader.supports(source, globalJar()))

    fun unsupportedReason(source: SourceBean): String = when (source.type) {
        0 -> "XML 接口源（type=0）桌面端暂未支持（需要 xstream 解 XML）"
        3 -> when {
            source.jar.isNullOrBlank() && globalJar().isBlank() -> "该源未配置 jar，配置顶层也没有 spider"
            source.api?.endsWith(".js", true) == true || source.api?.endsWith(".py", true) == true ->
                "JS/Python 脚本源（type=3）桌面端暂未支持"
            else -> "动态 jar 源（type=3）缺少 api 或 jar 字段"
        }
        else -> "未知源类型 type=" + source.type
    }

    /** 分类树 + 首页推荐位。 */
    suspend fun sorts(source: SourceBean): Outcome<AbsSortXml> = withContext(Dispatchers.IO) {
        if (!supports(source)) return@withContext Outcome.Err(unsupportedReason(source))
        val t0 = System.currentTimeMillis()
        val outcome = try {
            AppLog.i("desktop sorts req " + source.key)
            val body = when (source.type) {
                3 -> jarLoader.getSpider(source, globalJar()).homeContent(true).orEmpty()
                4 -> Http.get(api(source), siteClient) {
                    headers(source.header.orEmpty())
                    params("filter", "true")
                    val extend = SourceJsonParser.extendParam(source)
                    if (extend.isNotEmpty()) params("extend", extend)
                }
                else -> Http.get(api(source), siteClient) { headers(source.header.orEmpty()) }
            }
            val parsed = SourceJsonParser.parseSort(gson, body)
            if (parsed == null) {
                AppLog.e("desktop sorts failed " + source.key + ": 分类解析失败（响应 " + body.length + " 字节）")
                Outcome.Err("分类解析失败（响应 " + body.length + " 字节）")
            } else {
                AppLog.i("desktop sorts resp " + source.key + " " + (System.currentTimeMillis() - t0) + "ms len=" + body.length)
                // 首页推荐位（`list` 字段）如果没随分类一起下发，就不再额外请求，交给「分类页」承担
                Outcome.Ok(parsed)
            }
        } catch (t: Throwable) {
            AppLog.e("desktop sorts failed " + source.key + ": " + t.message)
            Outcome.Err(t.message ?: t.javaClass.simpleName)
        }
        // 首页请求即真实使用样本：成功/失败与耗时直接进站点健康。
        DesktopSiteHealth.record(source, outcome is Outcome.Ok, System.currentTimeMillis() - t0)
        outcome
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
            val body = if (source.type == 3) {
                jarLoader.getSpider(source, globalJar())
                    .categoryContent(sortId, page.toString(), true, HashMap(filterSelect))
                    .orEmpty()
            } else {
                Http.get(api(source), siteClient) {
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
                val body = if (source.type == 3) {
                    val spider = jarLoader.getSpider(source, globalJar())
                    if (page == null) spider.searchContent(wd, false).orEmpty()
                    else spider.searchContent(wd, false, page.toString()).orEmpty()
                } else {
                    Http.get(api(source), siteClient) {
                        headers(source.header.orEmpty())
                        params("ac", "detail")
                        params("wd", wd)
                        if (page != null) params("pg", page.toString())
                        if (source.type == 4) params("quick", "false")
                        val extend = SourceJsonParser.extendParam(source)
                        if (extend.isNotEmpty()) params("extend", extend)
                    }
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
            val t0 = System.currentTimeMillis()
            AppLog.i("desktop detail req " + source.key + " ids=" + id)
            val body = if (source.type == 3) {
                jarLoader.getSpider(source, globalJar()).detailContent(listOf(id)).orEmpty()
            } else {
                Http.get(api(source), siteClient) {
                    headers(source.header.orEmpty())
                    params("ac", "detail")
                    params("ids", id)
                    val extend = SourceJsonParser.extendParam(source)
                    if (extend.isNotEmpty()) params("extend", extend)
                }
            }
            AppLog.i("desktop detail resp " + source.key + " " + (System.currentTimeMillis() - t0) + "ms len=" + body.length)
            AppLog.i("desktop detail body: " + body.take(500))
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

    /** 播放解析结果：真实直链 + mpv 需要带的请求头。 */
    data class PlayResult(
        val url: String,
        val headers: Map<String, String> = emptyMap(),
        val isHls: Boolean = false,
        /** 站点 play 接口返回的弹幕地址（XML/JSON URL），为空表示需要自动搜索。 */
        val danmaku: String? = null,
    )

    /**
     * 解析某集的真实播放地址（对齐手机侧 `PlayLoader` 的 getPlay / playFromApi 规则）。
     *
     * type=4：GET `<api>?play=<episode url>&flag=<flag>&extend=<extend>`，响应 JSON
     *   `{parse, url, header, playUrl, jx}` —— 站点接口负责把分享页/防盗链地址换直链；
     * type=1：没有 play 接口，episode.url 是视频直链（isVideoFormat 才能播）。
     *
     * 返回 Err 的常见情形：需要网页嗅探（parse=1）、playUrl 二级解析、proxy:// 播放。
     */
    suspend fun play(
        source: SourceBean,
        episodeUrl: String,
        playFlag: String?,
    ): Outcome<PlayResult> = withContext(Dispatchers.IO) {
        if (!supports(source)) return@withContext Outcome.Err(unsupportedReason(source))
        if (episodeUrl.isBlank()) return@withContext Outcome.Err("播放地址为空")
        try {
            if (source.type == 3) {
                val body = jarLoader.getSpider(source, globalJar())
                    .playerContent(playFlag.orEmpty(), episodeUrl, emptyList<String>())
                    .orEmpty()
                normalizePlayResult(source, body, playFlag)
            } else if (source.type == 4) {
                val extend = SourceJsonParser.extendParam(source)
                val body = Http.get(api(source), siteClient) {
                    headers(source.header.orEmpty())
                    params("play", episodeUrl)
                    params("flag", playFlag.orEmpty())
                    if (extend.isNotEmpty()) params("extend", extend)
                }
                normalizePlayResult(source, body, playFlag)
            } else {
                if (DefaultConfig.isVideoFormat(episodeUrl)) {
                    Outcome.Ok(PlayResult(episodeUrl, mergedHeaders(source, emptyMap())))
                } else {
                    Outcome.Err("该地址需要网页嗅探播放（" + episodeUrl.take(80) + "…）")
                }
            }
        } catch (t: Throwable) {
            AppLog.e("desktop play failed " + source.key + " flag=" + playFlag + ": " + t.message)
            Outcome.Err(t.message ?: t.javaClass.simpleName)
        }
    }

    /** 把站点 play 接口的 JSON 解析成 [PlayResult]（规则对齐 `PlayLoader.normalizePlayerResult`）。 */
    private fun normalizePlayResult(
        source: SourceBean,
        body: String,
        playFlag: String?,
    ): Outcome<PlayResult> {
        val obj = JsonParser.parseString(body).asJsonObjectOrNull()
            ?: return Outcome.Err("play 接口响应不是 JSON（" + body.take(60) + "…）")
        val playUrl = obj.str("playUrl")
        val rawUrl = obj.str("url").orEmpty()
        val headers = obj.headerMap() ?: emptyMap()

        if (rawUrl.isEmpty() && playUrl.isNullOrBlank()) {
            return Outcome.Err("play 接口未返回播放地址")
        }
        if (!playUrl.isNullOrBlank()) {
            // playUrl 是二级解析/网页跳转，桌面端不内置嗅探引擎
            return Outcome.Err("该集需要二级网页解析（playUrl），桌面端暂不支持")
        }
        var parse = obj.optInt("parse", -1)
        var url = rawUrl

        if (url.startsWith("[") && url.endsWith("]")) {
            val array = JsonParser.parseString(url).asJsonArrayOrNull()
                ?: return Outcome.Err("play url 数组解析失败")
            // 桌面端播首段（多段视频暂不支持）
            url = array.firstNotNullOfOrNull { it.takeIf { e -> e.isJsonPrimitive }?.asString }
                ?: return Outcome.Err("play url 数组为空")
            parse = 0
        }
        when {
            url.startsWith("video://") -> {
                url = url.removePrefix("video://")
                parse = 1
            }
            url.startsWith("proxy://") -> {
                return Outcome.Err("该源走 proxy 播放，桌面端暂不支持")
            }
        }
        // 部分 jar 对直链也标 parse=1；地址本身是视频格式时直接播（等价于嗅探到同一条地址）
        if (DefaultConfig.isVideoFormat(url)) parse = 0
        if (parse != 0) {
            return Outcome.Err("该集需要网页嗅探解析（parse=" + parse + "）")
        }
        val isHls = url.contains(".m3u8", ignoreCase = true)
        val danmaku = obj.str("danmaku")?.takeIf { it.isNotBlank() }
            ?: obj.str("danmu")?.takeIf { it.isNotBlank() }
        return Outcome.Ok(PlayResult(url, mergedHeaders(source, headers), isHls, danmaku))
    }

    /** 播放头（result.header）与站点 header 合并，站点配置兜底；key 忽略大小写去重（重复 UA 会被服务器拒）。 */
    private fun mergedHeaders(source: SourceBean, playHeaders: Map<String, String>): Map<String, String> {
        val merged = LinkedHashMap<String, String>()
        fun putUnique(key: String, value: String) {
            if (key.isBlank()) return
            val existing = merged.keys.firstOrNull { it.equals(key, ignoreCase = true) }
            if (existing == null) merged[key] = value
        }
        playHeaders.forEach { (key, value) -> putUnique(key, value) }
        source.header.orEmpty().forEach { (key, value) -> putUnique(key, value) }
        // mpv 需要一个 UA 兜底（部分站点校验 Referer/UA）
        putUnique("User-Agent", DEFAULT_UA)
        return merged
    }

    private fun JsonObject.str(name: String): String? {
        val element = get(name) ?: return null
        return (element as? JsonPrimitive)?.takeIf { it.isString || it.isNumber }?.asString
    }

    private fun JsonObject.optInt(name: String, fallback: Int): Int {
        val element = get(name) as? JsonPrimitive ?: return fallback
        return element.asString.toDoubleOrNull()?.toInt() ?: fallback
    }

    /** header 可能写成 `header` 或 `headers`，且结构为对象或 JSON 字符串。 */
    private fun JsonObject.headerMap(): Map<String, String>? {
        for (name in listOf("header", "headers")) {
            val element = get(name) ?: continue
            val normalized: JsonObject = when {
                element.isJsonObject -> element.asJsonObject
                element.isJsonPrimitive -> runCatching {
                    JsonParser.parseString(element.asString).asJsonObject
                }.getOrNull() ?: continue
                else -> continue
            }
            val map = LinkedHashMap<String, String>()
            normalized.entrySet().forEach { (key, value) ->
                if (value.isJsonPrimitive) map[key] = value.asString
            }
            if (map.isNotEmpty()) return map
        }
        return null
    }

    private fun JsonElement.asJsonObjectOrNull(): JsonObject? = asJsonObjectOrNullSafe()

    private fun JsonElement.asJsonObjectOrNullSafe(): JsonObject? = try {
        asJsonObject
    } catch (t: Throwable) {
        null
    }

    private fun JsonElement.asJsonArrayOrNull(): JsonArray? = try {
        asJsonArray
    } catch (t: Throwable) {
        null
    }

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

    companion object {
        private const val DEFAULT_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Safari/537.36"
    }
}
