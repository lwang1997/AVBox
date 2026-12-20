package com.github.avbox.desktop.data

import com.github.avbox.desktop.DesktopPySource
import com.github.avbox.desktop.jarhost.DesktopJarHost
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
import com.github.avbox.osc.util.net.NetLog
import com.google.gson.Gson
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.util.Base64
import java.util.concurrent.TimeUnit

/**
 * 桌面端的源访问客户端。
 *
 * 与手机侧 `SortLoader` / `ListLoader` / `SearchLoader` / `DetailLoader` 的 `type=0/1/4` 分支
 * **逐参数对齐**（同一套 `ac/t/pg/ext/extend/f` 约定），差别只在于：
 *  - `type=0` 的 XML 响应由 [DesktopXmlSourceParser] 纯 DOM 解析（手机端用 XStream）；
 *  - 手机端为了 Spider 引入了体检、限时调用等机制，桌面端暂不覆盖；
 *  - `type=3` 动态 jar 由 [DesktopJarSpiderLoader] 在 JVM 内加载（dex2jar），
 *    只适用于纯 HTTP + JSON 的爬虫；依赖 WebView/Android UI 的 jar 仍会返回明确错误。
 *
 * 返回 [Outcome] 而不是抛异常：调用方（Compose 页面）需要把失败原因显示出来。
 */
class DesktopSourceClient(
    private val gson: Gson = Gson(),
    /** 配置顶层的全局 `spider` jar；站点自身没配 jar 时用它。 */
    private val globalJar: () -> String = { "" },
    /** Python 子进程爬虫宿主；由桌面启动层在运行时装配，测试时可留空。 */
    private val pySource: () -> DesktopPySource? = { null },
    /** 配置顶层地址：用于解析站点自带的相对 jar 路径（`./jar/XBPQ.jar`）。 */
    private val configUrl: () -> String = { "" },
    /**
     * 配置顶层 `flags[]`（VIP 平台线路名单），play 时原样传给 `playerContent(flag, id, vipFlags)`。
     * 手机端传的是 `ApiConfig.get().vipParseFlags`，桌面端此前传空数组，脚本会少走一条兜底分支。
     */
    private val vipFlags: () -> List<String> = { DesktopVipFlags.flags },
) {

    /** 与手机端 `ApiConfig.jarLoader` 一样是进程级单例：`/proxy?do=…` 也要能找同一份 jar。 */
    private val jarLoader = DesktopJarHost.shared(configUrl)

    /** 是否 .py 脚本源（type=3 且 api 以 .py 结尾）。 */
    private fun isPySource(source: SourceBean): Boolean =
        source.type == 3 && source.api?.trim()?.let {
            it.endsWith(".py", true) || it.contains(".py?", true)
        } == true

    /**
     * 弹幕代理：`/proxy?do=appdanmu|danmaku|danmu`。
     *
     * 手机端这类请求统一交给 spider.jar 的 `Proxy.proxy`（内部转 `Danmu.AppDanmu` 等），
     * 源脚本自己的 localProxy 不实现它。桌面端没有本地代理服务、也拿不到端口，
     * 所以干脆同进程调 jar 拿响应体。返回文本，失败返回 null。
     */
    fun danmakuProxyBody(params: Map<String, String>): String? {
        val jar = globalJar()
        if (jar.isBlank()) return null
        val result = jarLoader.proxyInvoke(jar, params) ?: return null
        val body = result.getOrNull(2) ?: return null
        return when (body) {
            is ByteArray -> body.toString(Charsets.UTF_8)
            // jar 的 Proxy 返回的是流（手机端由 HostProxy 直接往 socket 里灌）
            is java.io.InputStream -> runCatching {
                body.use { it.readBytes().toString(Charsets.UTF_8) }
            }.getOrNull()
            else -> body.toString()
        }
    }

    /**
     * 走 Python 桥执行一个 spider 操作，返回原始 JSON 字符串。
     * 非 py 源返回 null，由调用方走原有 HTTP/jar 分支。
     */
    private fun pyBody(source: SourceBean, op: String, args: Map<String, Any?>): String? {
        if (!isPySource(source)) return null
        val host = pySource()?.get(source) ?: run {
            AppLog.e("desktop py host unavailable: " + source.key, "python bridge not ready")
            return null
        }
        return when (op) {
            "home" -> host.home(args["filter"] as? Boolean ?: true)
            "homeVideo" -> host.homeVideo()
            "category" -> host.category(
                args["tid"] as? String,
                args["pg"] as? String ?: "1",
                args["filter"] as? Boolean ?: true,
                @Suppress("UNCHECKED_CAST") args["extend"] as? HashMap<String, String>,
            )
            "detail" -> host.detail(args["ids"] as? List<String> ?: emptyList())
            "search" -> host.search(args["wd"] as? String, args["quick"] as? Boolean ?: false)
            "play" -> host.play(
                args["flag"] as? String,
                args["id"] as? String ?: "",
                @Suppress("UNCHECKED_CAST") args["vipFlags"] as? List<String>,
            )
            "action" -> host.action(args["action"] as? String ?: "")
            else -> null
        }
    }

    /** 按源类型取 play 的原始响应体（py 桥 / jar / HTTP play 接口）。 */
    private suspend fun playBody(source: SourceBean, episodeUrl: String, playFlag: String?): String = when {
        isPySource(source) -> pyBody(source, "play", mapOf(
            "flag" to playFlag, "id" to episodeUrl, "vipFlags" to vipFlags(),
        )).orEmpty()
        source.type == 3 -> NetLog.withSite(source.key, source.name) {
            jarLoader.getSpider(source, globalJar())
                .playerContent(playFlag.orEmpty(), episodeUrl, vipFlags())
        }.orEmpty()
        else -> {
            val extend = SourceJsonParser.extendParam(source)
            Http.get(api(source), siteClient) {
                site(source.key, source.name)
                headers(source.header.orEmpty())
                params("play", episodeUrl)
                params("flag", playFlag.orEmpty())
                if (extend.isNotEmpty()) params("extend", extend)
            }
        }
    }

    /**
     * 判断 play 结果是不是「没解码出来的加密 id」：`parse=1` 且 url 不是 http。
     *
     * 正常的 parse=1 是给一个网页地址去嗅探；拿到 `zijian_xxx` / `CO4K_xxx` 这类
     * 脚本内部 id 说明站点脚本的解码失败了（通常是 spider 实例状态被清空）。
     */
    private fun isUndecodedId(body: String): Boolean {
        if (body.isBlank()) return false
        val obj = JsonParser.parseString(body).asJsonObjectOrNull() ?: return false
        if (obj.optInt("parse", 0) != 1) return false
        val url = obj.str("url") ?: return false
        return !url.startsWith("http", ignoreCase = true)
    }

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
        source.type == 0 || source.type == 1 || source.type == 4 ||
            (source.type == 3 && (isPySource(source) || jarLoader.supports(source, globalJar())))

    /** 是否 Python 脚本源：体检据此放宽单站超时，避免低于桥内部请求超时。 */
    fun isPythonSource(source: SourceBean): Boolean = isPySource(source)

    /** Python 桥是否就绪；未就绪时 py 源不参与探测（否则整批被标红）。 */
    fun pyBridgeReady(): Boolean = pySource() != null

    fun unsupportedReason(source: SourceBean): String = when (source.type) {
        3 -> when {
            isPySource(source) -> "Python 源桥未就绪（缺 python 运行时或 runner）"
            source.api?.endsWith(".js", true) == true -> "JS 脚本源（type=3）桌面端暂未支持"
            source.jar.isNullOrBlank() && globalJar().isBlank() -> "该源未配置 jar，配置顶层也没有 spider"
            else -> "动态 jar 源（type=3）缺少 api 或 jar 字段"
        }
        else -> "未知源类型 type=" + source.type
    }

    /**
     * 直接取某个 jar 源的 spider 实例。
     *
     * 专供桌面「源配置中心」：jar 里 `Config` 的 `homeContent` / `categoryContent` 是纯数据接口，
     * 桌面端可以照原样调用（`detailContent` 才是 Android 弹窗，绝不能调）。
     */
    fun jarSpider(source: SourceBean): com.github.catvod.crawler.Spider? = try {
        jarLoader.getSpider(source, globalJar())
    } catch (t: Throwable) {
        AppLog.e("echo-desktop jar spider failed: " + source.key + " " + t.message)
        null
    }

    /** 取某个源所用 jar 的类加载器：反射调 jar 内部工具（配置文件位置、清弹幕缓存等）。 */
    fun jarClassLoader(source: SourceBean): ClassLoader? = try {
        jarLoader.classLoaderFor(source, globalJar())
    } catch (t: Throwable) {
        AppLog.e("echo-desktop jar classloader failed: " + source.key + " " + t.message)
        null
    }

    /**
     * 首屏视频推荐（`homeVideoContent()`），对齐手机端 `ListLoader.homeRecList` 的 type=3 分支。
     *
     * 只有 jar / py 源有这条接口；其他类型返回 `Ok(null)`，由调用方回退到 `homeContent.list`。
     */
    suspend fun homeVideo(source: SourceBean): Outcome<List<Movie.Video>?> = withContext(Dispatchers.IO) {
        if (source.type != 3) return@withContext Outcome.Ok(null)
        if (!supports(source)) return@withContext Outcome.Err(unsupportedReason(source))
        try {
            val body = if (isPySource(source)) {
                pyBody(source, "homeVideo", emptyMap()).orEmpty()
            } else {
                jarLoader.getSpider(source, globalJar()).homeVideoContent().orEmpty()
            }
            if (body.isBlank()) return@withContext Outcome.Ok(null)
            AppLog.i("desktop homeVideo resp " + source.key + " len=" + body.length)
            Outcome.Ok(SourceJsonParser.parseList(gson, body)?.movie?.videoList)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            AppLog.e("desktop homeVideo failed " + source.key + ": " + t.message)
            Outcome.Err(t.message ?: t.javaClass.simpleName)
        }
    }

    /** 分类树 + 首页推荐位。 */
    suspend fun sorts(source: SourceBean, recordHealth: Boolean = true): Outcome<AbsSortXml> = withContext(Dispatchers.IO) {
        if (!supports(source)) return@withContext Outcome.Err(unsupportedReason(source))
        val t0 = System.currentTimeMillis()
        val outcome = try {
            AppLog.i("desktop sorts req " + source.key)
            val body = when {
                isPySource(source) -> pyBody(source, "home", mapOf("filter" to true)).orEmpty()
                source.type == 3 -> NetLog.withSite(source.key, source.name) {
                    jarLoader.getSpider(source, globalJar()).homeContent(true)
                }.orEmpty()
                source.type == 4 -> Http.get(api(source), siteClient) {
                    site(source.key, source.name)
                    headers(source.header.orEmpty())
                    params("filter", "true")
                    val extend = SourceJsonParser.extendParam(source)
                    if (extend.isNotEmpty()) params("extend", extend)
                }
                else -> Http.get(api(source), siteClient) {
                    site(source.key, source.name)
                    headers(source.header.orEmpty())
                }
            }
            val parsed = if (isPySource(source) && body.isEmpty()) {
                // 桥返回 null（脚本未就绪 / 首页超时）不是「空响应」：不能当成分类为空的站点，
                // 否则会误判成「仅搜索源」并白跑一轮试搜
                null
            } else if (source.type == 0) {
                DesktopXmlSourceParser.parseSort(body)
            } else {
                SourceJsonParser.parseSort(gson, body)
            }
            if (parsed == null) {
                val reason = if (isPySource(source) && body.isEmpty()) {
                    "Python 源无响应（脚本未就绪或首页请求超时）"
                } else {
                    "分类解析失败（响应 " + body.length + " 字节）"
                }
                AppLog.e("desktop sorts failed " + source.key + ": " + reason)
                Outcome.Err(reason)
            } else {
                AppLog.i("desktop sorts resp " + source.key + " " + (System.currentTimeMillis() - t0) + "ms len=" + body.length)
                // 首页推荐位（`list` 字段）如果没随分类一起下发，就不再额外请求，交给「分类页」承担
                Outcome.Ok(parsed)
            }
        } catch (t: Throwable) {
            // DesktopLogSink 没实现 printThrowable，堆栈必须自己拼进消息才能落到日志文件
            AppLog.e(
                "desktop sorts failed " + source.key,
                (t.message ?: t.javaClass.simpleName) + "\n" + t.stackTraceToString().take(1500),
            )
            Outcome.Err(t.message ?: t.javaClass.simpleName)
        }
        // 首页请求即真实使用样本：成功/失败与耗时直接进站点健康。
        // 体检自己会写权威结论（单次即可定档），传 false 避免同一站点被写两次、后到的旁路采样覆盖结论。
        if (recordHealth) {
            DesktopSiteHealth.record(source, outcome is Outcome.Ok, System.currentTimeMillis() - t0)
        }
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
            val pyCat = if (isPySource(source)) pyBody(source, "category", mapOf(
                "tid" to sortId, "pg" to page.toString(), "filter" to true, "extend" to HashMap(filterSelect),
            )) else null
            val body = if (pyCat != null) {
                pyCat
            } else if (source.type == 3) {
                NetLog.withSite(source.key, source.name) {
                    jarLoader.getSpider(source, globalJar())
                        .categoryContent(sortId, page.toString(), true, HashMap(filterSelect))
                }.orEmpty()
            } else {
                Http.get(api(source), siteClient) {
                    site(source.key, source.name)
                    headers(source.header.orEmpty())
                    params("ac", if (source.type == 0) "videolist" else "detail")
                    params("t", sortId)
                    params("pg", page.toString())
                    if (source.type == 4) {
                        params("filter", "true")
                        params("ext", base64Json(filterSelect))
                    } else {
                        params(filterSelect)
                        // XML 源与手机端一致：f 始终带上，无筛选时为空串
                        if (source.type == 0) {
                            params("f", if (filterSelect.isEmpty()) "" else json(filterSelect))
                        } else if (filterSelect.isNotEmpty()) {
                            params("f", json(filterSelect))
                        }
                    }
                    val extend = SourceJsonParser.extendParam(source)
                    if (extend.isNotEmpty()) params("extend", extend)
                }
            }
            val parsed = if (source.type == 0) {
                DesktopXmlSourceParser.parseList(body)
            } else {
                SourceJsonParser.parseList(gson, body)
            }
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
                val pySearch = if (isPySource(source)) pyBody(source, "search", mapOf("wd" to wd, "quick" to false)) else null
                val body = if (pySearch != null) {
                    pySearch
                } else if (source.type == 3) {
                    val spider = jarLoader.getSpider(source, globalJar())
                    NetLog.withSite(source.key, source.name) {
                        if (page == null) spider.searchContent(wd, false)
                        else spider.searchContent(wd, false, page.toString())
                    }.orEmpty()
                } else {
                    Http.get(api(source), siteClient) {
                        site(source.key, source.name)
                        headers(source.header.orEmpty())
                        // XML 源的搜索接口不带 ac
                        if (source.type != 0) params("ac", "detail")
                        params("wd", wd)
                        if (page != null) params("pg", page.toString())
                        if (source.type == 4) params("quick", "false")
                        val extend = SourceJsonParser.extendParam(source)
                        if (extend.isNotEmpty()) params("extend", extend)
                    }
                }
                val parsed = if (source.type == 0) {
                    DesktopXmlSourceParser.parseList(body)
                } else {
                    SourceJsonParser.parseList(gson, body)
                }
                parsed?.let { SourceJsonParser.normalizeUrls(it, source.key) }
                Outcome.Ok(parsed)
            } catch (t: Throwable) {
                AppLog.i("desktop search failed " + source.key + ": " + t.message)
                Outcome.Err(t.message ?: t.javaClass.simpleName)
            }
        }

    /**
     * 列表项携带的 `action`（云盘配置卡「登入自己 / 清除缓存」、备份、关于这类按钮）。
     *
     * 与手机端 `SourceViewModel.action` 同口径：只认 type=3 的动态 jar / py 源，
     * 其余源返回空串（调用方无需区分，照常刷新列表即可）。
     * 返回值是 jar 给的原始文本，语义由调用方按 `msg` 消费。
     */
    suspend fun action(source: SourceBean, action: String): Outcome<String> = withContext(Dispatchers.IO) {
        if (action.isBlank()) return@withContext Outcome.Ok("")
        if (!supports(source)) return@withContext Outcome.Err(unsupportedReason(source))
        try {
            val t0 = System.currentTimeMillis()
            AppLog.i("desktop action req " + source.key + " action=" + action.take(160))
            val body = when {
                isPySource(source) -> pyBody(source, "action", mapOf("action" to action))
                    ?: return@withContext Outcome.Err("Python 源桥未就绪（缺 python 运行时或 runner）")
                source.type == 3 -> jarLoader.getSpider(source, globalJar()).action(action).orEmpty()
                else -> ""
            }
            AppLog.i("desktop action resp " + source.key + " " + (System.currentTimeMillis() - t0) + "ms len=" + body.length)
            Outcome.Ok(body)
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            AppLog.e("desktop action failed " + source.key + ": " + t.message)
            Outcome.Err(t.message ?: t.javaClass.simpleName)
        }
    }

    /** 详情（含剧集线路）。 */
    suspend fun detail(source: SourceBean, id: String): Outcome<Movie.Video?> = withContext(Dispatchers.IO) {
        if (!supports(source)) return@withContext Outcome.Err(unsupportedReason(source))
        try {
            val t0 = System.currentTimeMillis()
            AppLog.i("desktop detail req " + source.key + " ids=" + id)
            val pyDetail = if (isPySource(source)) pyBody(source, "detail", mapOf("ids" to listOf(id))) else null
            val body = if (pyDetail != null) {
                pyDetail
            } else if (source.type == 3) {
                NetLog.withSite(source.key, source.name) {
                    jarLoader.getSpider(source, globalJar()).detailContent(listOf(id))
                }.orEmpty()
            } else {
                Http.get(api(source), siteClient) {
                    site(source.key, source.name)
                    headers(source.header.orEmpty())
                    params("ac", if (source.type == 0) "videolist" else "detail")
                    params("ids", id)
                    val extend = SourceJsonParser.extendParam(source)
                    if (extend.isNotEmpty()) params("extend", extend)
                }
            }
            AppLog.i("desktop detail resp " + source.key + " " + (System.currentTimeMillis() - t0) + "ms len=" + body.length)
            AppLog.i("desktop detail body: " + body.take(500))
            val parsed = if (source.type == 0) {
                DesktopXmlSourceParser.parseList(body)
            } else {
                SourceJsonParser.parseList(gson, body)
            }
            if (parsed == null) {
                Outcome.Err("详情解析失败（响应 " + body.length + " 字节）")
            } else {
                SourceJsonParser.normalizeUrls(parsed, source.key)
                val video = parsed.movie?.videoList?.firstOrNull()
                if (video == null) Outcome.Err("详情为空") else Outcome.Ok(video)
            }
        } catch (c: CancellationException) {
            // 切换影片会取消旧请求；取消必须透传，否则旧结果会被当成正常结果提交，
            // 表现为「详情页标题/海报和点击的视频对不上」。
            throw c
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
        /** 站点 play 返回的歌词地址/内容（LRC/SRT/ASS），音乐模式使用。 */
        val lyric: String? = null,
        /** 片头秒数（st）：起播跳到该位置，并抑制社区片头提示。 */
        val stSeconds: Int = 0,
        /** 片尾秒数（et）：播放到「时长 - et」即视为进入片尾。 */
        val etSeconds: Int = 0,
        /** 该地址还需要走配置里的网页解析线路（`parses`）才能播放。 */
        val needParse: Boolean = false,
    )

    /**
     * 解析某集的真实播放地址（对齐手机侧 `PlayLoader` 的 getPlay / playFromApi 规则）。
     *
     * type=4：GET `<api>?play=<episode url>&flag=<flag>&extend=<extend>`，响应 JSON
     *   `{parse, url, header, playUrl, jx}` —— 站点接口负责把分享页/防盗链地址换直链；
     * type=0/1：没有 play 接口，episode.url 是视频直链（isVideoFormat 才能播），否则走网页嗅探。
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
            if (source.type == 3 || source.type == 4 || isPySource(source)) {
                AppLog.i("desktop play req " + source.key + " flag=" + playFlag +
                    " vipFlags=" + vipFlags().size + " id=" + episodeUrl.take(160))
                var body = playBody(source, episodeUrl, playFlag)
                // py 源的解码状态挂在 spider 实例上：如果实例被换过（进程重启 / handle 重建），
                // play 只能拿到空状态 → 返回 parse=1 + 脚本内部加密 id。这种情况自愈一次：
                // 重建实例并重放 detail 恢复状态，再重试 play。
                if (isPySource(source) && isUndecodedId(body)) {
                    // resetState 返回 false = 实例没换过、状态还在，说明是站点侧拒绝解码，
                    // 重建无用（省掉一次 10 秒的 start+detail 重放）
                    val healed = pySource()?.resetState(source) == true
                    AppLog.i("desktop play undecoded " + source.key + " healed=" + healed)
                    if (healed) {
                        body = playBody(source, episodeUrl, playFlag)
                    }
                }
                AppLog.i("desktop play resp " + source.key + " len=" + body.length + " body=" + body.take(600))
                // body 为空：py 桥是超时/进程异常，jar 源是 spider 自己什么都没回。
                // 直接说清楚，别让用户看到「响应不是 JSON」这种内部措辞。
                if (body.isBlank()) {
                    return@withContext Outcome.Err(
                        if (isPySource(source)) {
                            "源站响应超时（该线路解码较慢，可换线路重试）"
                        } else {
                            "源站返回空响应（spider 没有给出 play 结果，可换线路或换源）"
                        },
                    )
                }
                normalizePlayResult(source, body, playFlag)
            } else {
                if (DefaultConfig.isVideoFormat(episodeUrl)) {
                    Outcome.Ok(PlayResult(episodeUrl, mergedHeaders(source, emptyMap())))
                } else {
                    // 没有 play 接口：尝试从网页/JSON 里提取 m3u8、mp4 直链
                    val sniffed = sniffPlayableOrWeb(episodeUrl, mergedHeaders(source, emptyMap()))
                    if (sniffed != null) {
                        Outcome.Ok(sniffed)
                    } else {
                        Outcome.Err("网页嗅探未找到可播放直链（" + episodeUrl.take(80) + "…）")
                    }
                }
            }
        } catch (t: Throwable) {
            AppLog.e("desktop play failed " + source.key + " flag=" + playFlag + ": " + t.message)
            Outcome.Err(t.message ?: t.javaClass.simpleName)
        }
    }

    /** 图片阅读页数据：图片地址列表 + 加载图片需要的请求头。 */
    data class PicturePages(val images: List<String>, val headers: Map<String, String>)

    /**
     * 图片章节：请求方式与 [play] 完全一致，只解析 `pics://` 图片列表。
     *
     * 手机端在 `playerContent` 返回的 JSON 里取 `playUrl + url`，以 `&&` 分隔多张图；
     * 部分源直接在剧集地址里给 `pics://…`，优先判断。
     */
    suspend fun pictures(
        source: SourceBean,
        episodeUrl: String,
        playFlag: String?,
    ): Outcome<PicturePages> = withContext(Dispatchers.IO) {
        if (!supports(source)) return@withContext Outcome.Err(unsupportedReason(source))
        try {
            val headers = mergedHeaders(source, emptyMap())
            val direct = parsePictureList(episodeUrl)
            if (direct.isNotEmpty()) return@withContext Outcome.Ok(PicturePages(direct, headers))
            val body = when (source.type) {
                3 -> jarLoader.getSpider(source, globalJar())
                    .playerContent(playFlag.orEmpty(), episodeUrl, vipFlags())
                    .orEmpty()
                4 -> {
                    val extend = SourceJsonParser.extendParam(source)
                    Http.get(api(source), siteClient) {
                        site(source.key, source.name)
                        headers(source.header.orEmpty())
                        params("play", episodeUrl)
                        params("flag", playFlag.orEmpty())
                        if (extend.isNotEmpty()) params("extend", extend)
                    }
                }
                else -> return@withContext Outcome.Err("该源不是图片类型（type=${source.type}）")
            }
            val images = parsePictureBody(body)
            if (images.isEmpty()) {
                Outcome.Err("不是图片章节（响应未返回 pics:// 地址）")
            } else {
                Outcome.Ok(PicturePages(images, headers))
            }
        } catch (t: Throwable) {
            AppLog.e("desktop picture failed " + source.key + " flag=" + playFlag + ": " + t.message)
            Outcome.Err(t.message ?: t.javaClass.simpleName)
        }
    }

    private fun parsePictureBody(body: String): List<String> {
        val obj = runCatching { JsonParser.parseString(body).asJsonObject }.getOrNull()
            ?: return emptyList()
        val playUrl = obj.str("playUrl").orEmpty()
        val raw = obj.get("url") ?: return emptyList()
        val values = when {
            raw.isJsonArray -> raw.asJsonArray.mapNotNull { element ->
                element.takeIf { it.isJsonPrimitive }?.asString
            }
            raw.isJsonPrimitive -> listOf(raw.asString)
            else -> emptyList()
        }
        val images = ArrayList<String>()
        for (value in values) images.addAll(parsePictureList(playUrl + value))
        return images
    }

    private fun parsePictureList(value: String): List<String> {
        val text = value.trim()
        if (!text.startsWith("pics://", ignoreCase = true)) return emptyList()
        return text.substring("pics://".length)
            .split("&&")
            .map { it.trim() }
            .filter { it.startsWith("http", ignoreCase = true) }
    }

    /**
     * 源工具：按动作请求原始响应文本，不做解析。
     *
     * 与 [sorts] / [category] / [search] / [detail] / [play] 使用同一套地址与参数约定，
     * 供单源调试展示「服务器到底返回了什么」；`LOAD` 不发请求（配置信息由调试器拼装）。
     */
    suspend fun rawCall(
        source: SourceBean,
        action: DesktopDebugAction,
        tid: String = "",
        page: Int = 1,
        key: String = "",
        ids: String = "",
        flag: String = "",
        id: String = "",
    ): Outcome<String> = withContext(Dispatchers.IO) {
        if (!supports(source)) return@withContext Outcome.Err(unsupportedReason(source))
        if (action == DesktopDebugAction.LOAD) {
            return@withContext Outcome.Err("LOAD 动作不发起网络请求")
        }
        try {
            val body = when (action) {
                DesktopDebugAction.HOME -> when (source.type) {
                    3 -> jarLoader.getSpider(source, globalJar()).homeContent(true).orEmpty()
                    4 -> Http.get(api(source), siteClient) {
                        site(source.key, source.name)
                        headers(source.header.orEmpty())
                        params("filter", "true")
                        val extend = SourceJsonParser.extendParam(source)
                        if (extend.isNotEmpty()) params("extend", extend)
                    }
                    else -> Http.get(api(source), siteClient) {
                        site(source.key, source.name)
                        headers(source.header.orEmpty())
                    }
                }

                DesktopDebugAction.CATEGORY -> when (source.type) {
                    3 -> jarLoader.getSpider(source, globalJar())
                        .categoryContent(tid.ifEmpty { null }, page.toString(), true, HashMap())
                        .orEmpty()
                    else -> Http.get(api(source), siteClient) {
                        site(source.key, source.name)
                        headers(source.header.orEmpty())
                        params("ac", if (source.type == 0) "videolist" else "detail")
                        params("t", tid)
                        params("pg", page.toString())
                        if (source.type == 0) {
                            params("f", "")
                        } else if (source.type == 4) {
                            params("filter", "true")
                            params("ext", base64Json(emptyMap()))
                        }
                        val extend = SourceJsonParser.extendParam(source)
                        if (extend.isNotEmpty()) params("extend", extend)
                    }
                }

                DesktopDebugAction.SEARCH -> when (source.type) {
                    3 -> jarLoader.getSpider(source, globalJar())
                        .searchContent(key.ifEmpty { null }, false, page.toString())
                        .orEmpty()
                    else -> Http.get(api(source), siteClient) {
                        site(source.key, source.name)
                        headers(source.header.orEmpty())
                        if (source.type != 0) params("ac", "detail")
                        params("wd", key)
                        params("pg", page.toString())
                        if (source.type == 4) params("quick", "false")
                        val extend = SourceJsonParser.extendParam(source)
                        if (extend.isNotEmpty()) params("extend", extend)
                    }
                }

                DesktopDebugAction.DETAIL -> when (source.type) {
                    3 -> jarLoader.getSpider(source, globalJar())
                        .detailContent(splitIds(ids))
                        .orEmpty()
                    else -> Http.get(api(source), siteClient) {
                        site(source.key, source.name)
                        headers(source.header.orEmpty())
                        params("ac", if (source.type == 0) "videolist" else "detail")
                        params("ids", ids)
                        val extend = SourceJsonParser.extendParam(source)
                        if (extend.isNotEmpty()) params("extend", extend)
                    }
                }

                DesktopDebugAction.PLAY -> when (source.type) {
                    3 -> jarLoader.getSpider(source, globalJar())
                        .playerContent(flag.ifEmpty { null }, id, vipFlags())
                        .orEmpty()
                    4 -> Http.get(api(source), siteClient) {
                        site(source.key, source.name)
                        headers(source.header.orEmpty())
                        params("play", id)
                        params("flag", flag)
                        val extend = SourceJsonParser.extendParam(source)
                        if (extend.isNotEmpty()) params("extend", extend)
                    }
                    // type=0/1 没有 play 接口：地址本身即播放地址
                    else -> "url=" + id + "\nnote=type=0/1 无 play 接口，地址直出"
                }

                DesktopDebugAction.LOAD -> ""
            }
            if (action == DesktopDebugAction.PLAY) {
                AppLog.i("desktop raw play resp " + source.key + " len=" + body.length + " body=" + body.take(600))
            }
            Outcome.Ok(body)
        } catch (e: kotlinx.coroutines.CancellationException) {            throw e
        } catch (t: Throwable) {
            AppLog.e("desktop debug raw failed " + source.key + " action=" + action + ": " + t.message)
            Outcome.Err(t.message ?: t.javaClass.simpleName)
        }
    }

    private fun splitIds(text: String): List<String> =
        text.split(Regex("[,\\uFF0C\\s;\\uFF1B]+")).map { it.trim() }.filter { it.isNotEmpty() }

    /**
     * 某个地址是不是视频直链（对齐手机端 `PlayUrlResolver.checkVideoFormat`）。
     *
     * type=3 源如果声明了 `manualVideoCheck()`，就**完全采用** jar 的 `isVideoFormat`，
     * 宿主不再按扩展名/关键字另做一套猜测；jar 判定为网页时照旧交给下面的嗅探分支。
     */
    private fun videoFormatCheck(source: SourceBean, url: String): Boolean {
        if (url.contains("url=http") || url.contains(".html")) return false
        if (source.type == 3) {
            runCatching { spiderVideoCheck(source, url) }.getOrNull()?.let { return it }
        }
        return DefaultConfig.isVideoFormat(url)
    }

    /** 返回 null 表示该源没声明 `manualVideoCheck`（或实例取不到），交回宿主判定。 */
    private fun spiderVideoCheck(source: SourceBean, url: String): Boolean? {
        if (isPySource(source)) {
            val host = pySource()?.get(source) ?: return null
            if (!host.manualVideoCheck()) return null
            return host.isVideoFormat(url)
        }
        val spider = jarLoader.getSpider(source, globalJar())
        if (!spider.manualVideoCheck()) return null
        return spider.isVideoFormat(url)
    }

    /** 把站点 play 接口的 JSON 解析成 [PlayResult]（规则对齐 `PlayLoader.normalizePlayerResult`）。 */
    private suspend fun normalizePlayResult(
        source: SourceBean,
        body: String,
        playFlag: String?,
    ): Outcome<PlayResult> {
        // 有的源直接回 HTML / 空串，parseString 会抛异常；统一转成可读文案，
        // 不要把 MalformedJsonException 这种内部异常原样甩给用户。
        val obj = runCatching { JsonParser.parseString(body).asJsonObjectOrNull() }.getOrNull()
            ?: return Outcome.Err("源站返回的不是 JSON（" + body.trim().take(80) + "…）")
        val playUrl = obj.str("playUrl")
        // `url` 允许是数组：TVBox 的写法是 ["线路名","地址","线路名","地址"] 或纯地址列表，
        // 桌面端只取第一条能播的（多线路切换暂不做）。
        val rawUrl = obj.playUrlField()
        val headers = obj.headerMap() ?: emptyMap()
        val danmaku = obj.str("danmaku")?.takeIf { it.isNotBlank() }
        val lyric = obj.str("lyric")?.takeIf { it.isNotBlank() }
            ?: obj.str("danmu")?.takeIf { it.isNotBlank() }
        val stSeconds = obj.optInt("st", 0).coerceAtLeast(0)
        val etSeconds = obj.optInt("et", 0).coerceAtLeast(0)

        if (rawUrl.isEmpty() && playUrl.isNullOrBlank()) {
            // 失败原因通常在上游的 msg/message/error 里（例如解析服务的 key 失效）。
            // 原样带出来——只说「未返回播放地址」会把锅甩给桌面，误导用户去换源之外的地方找原因。
            var reason: String? = null
            for (key in listOf("msg", "message", "error", "info")) {
                val value = obj.str(key)?.trim()
                if (!value.isNullOrEmpty()) {
                    reason = value.take(120)
                    break
                }
            }
            val code = obj.optInt("code", Int.MIN_VALUE)
            val detail = when {
                reason != null && code != Int.MIN_VALUE && code != 200 -> "code=$code，$reason"
                reason != null -> reason
                code != Int.MIN_VALUE && code != 200 -> "code=$code"
                else -> ""
            }
            return Outcome.Err(
                if (detail.isEmpty()) {
                    "源站未返回播放地址（spider 解析失败，可换线路或换源）"
                } else {
                    "源站解析失败：$detail"
                },
            )
        }
        if (!playUrl.isNullOrBlank()) {
            // playUrl 是二级网页：先直接嗅探；失败再交给配置里的解析线路
            val sniffed = sniffPlayableOrWeb(playUrl, mergedHeaders(source, headers))
            if (sniffed != null) {
                return Outcome.Ok(
                    sniffed.copy(
                        danmaku = danmaku,
                        lyric = lyric,
                        stSeconds = stSeconds,
                        etSeconds = etSeconds,
                    ),
                )
            }
            return if (DesktopParseConfig.beans.isNotEmpty()) {
                Outcome.Ok(
                    PlayResult(
                        url = playUrl,
                        headers = mergedHeaders(source, headers),
                        danmaku = danmaku,
                        lyric = lyric,
                        stSeconds = stSeconds,
                        etSeconds = etSeconds,
                        needParse = true,
                    ),
                )
            } else {
                Outcome.Err("该集需要二级网页解析（playUrl），未嗅探到直链")
            }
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
                // 手机端会改写成内置 /proxy 服务；桌面端没有该服务，去掉前缀取真实地址
                url = url.removePrefix("proxy://")
            }
        }
        // jar 给的是「手机端代理地址」（do=pan…）：桌面端没有内置代理，改调 jar 自己的解析拿直链
        if (DesktopPanResolver.isProxyUrl(url)) {
            val resolved = try {
                DesktopPanResolver.resolve(url, jarLoader.classLoaderFor(source, globalJar()))
            } catch (t: Throwable) {
                AppLog.e("desktop pan play failed " + source.key + ": " + t.message)
                return Outcome.Err("网盘直链解析失败：" + (t.message ?: t.javaClass.simpleName))
            }
            val upstreamHeaders = mergedHeaders(source, headers)
            // 「Go/Java 多线程代理」在 Windows 上跑不起来（jar 的 pvideo 只有 Android ABI），
            // 但开关的语义要生效：Java 稳定档压到 2 路，Go 高性能档用满 jar 建议并发。
            val threads = DesktopProxyEngine.limitThreads(resolved.threads)
            // 直链不能直接给播放器：夸克 CDN 对开放式 Range 限速 ~100KB/s，必须走本地分段代理
            val local = DesktopPanStream.wrap(
                direct = resolved.url,
                headers = upstreamHeaders,
                threads = threads,
                label = source.key.orEmpty(),
            )
            if (local != null) {
                AppLog.i(
                    "echo-desktop pan play via local stream " + source.key +
                        " threads=" + threads + " engine=" + DesktopProxyEngine.proxyMode()
                )
                return Outcome.Ok(
                    PlayResult(
                        url = local,
                        headers = emptyMap(),
                        danmaku = danmaku,
                        lyric = lyric,
                        stSeconds = stSeconds,
                        etSeconds = etSeconds,
                    ),
                )
            }
            return Outcome.Ok(
                PlayResult(
                    url = resolved.url,
                    headers = upstreamHeaders,
                    danmaku = danmaku,
                    lyric = lyric,
                    stSeconds = stSeconds,
                    etSeconds = etSeconds,
                ),
            )
        }
        // 指向手机侧本地代理的 B 站地址（do=bili…）桌面端没这个服务，改走内置解析取 mp4 直链
        if (DesktopBiliResolver.isProxyUrl(url)) {
            val resolved = try {
                DesktopBiliResolver.resolve(url, mergedHeaders(source, headers), siteClient)
            } catch (t: Throwable) {
                AppLog.e("desktop bili proxy failed " + source.key + ": " + t.message)
                return Outcome.Err("B 站直链解析失败：" + (t.message ?: t.javaClass.simpleName))
            }
            return Outcome.Ok(
                PlayResult(
                    url = resolved.url,
                    headers = mergedHeaders(source, resolved.headers),
                    danmaku = danmaku,
                    lyric = lyric,
                    stSeconds = stSeconds,
                    etSeconds = etSeconds,
                ),
            )
        }
        // `jx=1`：脚本明确要求这条线路交给网页/解析器（对齐手机端 `PlaybackFetch` 的 jx 口径）。
        // 放在下面 isVideoFormat 判断之前：地址本身就是视频格式时仍会被拉回直连，不会误伤直链。
        if (obj.str("jx") == "1") parse = 1
        // 部分 jar 对直链也标 parse=1；地址本身是视频格式时直接播（等价于嗅探到同一条地址）
        if (videoFormatCheck(source, url)) parse = 0
        if (parse != 0) {
            val pageUrl = when {
                url.startsWith("http", ignoreCase = true) -> url
                playUrl?.startsWith("http", ignoreCase = true) == true -> playUrl
                else -> null
            }
            val sniffed = pageUrl?.let { sniffPlayableOrWeb(it, mergedHeaders(source, headers)) }
            if (sniffed != null) {
                return Outcome.Ok(
                    sniffed.copy(
                        danmaku = danmaku,
                        lyric = lyric,
                        stSeconds = stSeconds,
                        etSeconds = etSeconds,
                    ),
                )
            }
            return if (pageUrl != null && DesktopParseConfig.beans.isNotEmpty()) {
                Outcome.Ok(
                    PlayResult(
                        url = pageUrl,
                        headers = mergedHeaders(source, headers),
                        danmaku = danmaku,
                        lyric = lyric,
                        stSeconds = stSeconds,
                        etSeconds = etSeconds,
                        needParse = true,
                    ),
                )
            } else {
                Outcome.Err("该集需要网页嗅探解析（parse=" + parse + "），未找到可播放直链")
            }
        }
        val isHls = url.contains(".m3u8", ignoreCase = true)
        return Outcome.Ok(
            PlayResult(
                url = url,
                headers = mergedHeaders(source, headers),
                isHls = isHls,
                danmaku = danmaku,
                lyric = lyric,
                stSeconds = stSeconds,
                etSeconds = etSeconds,
            ),
        )
    }

    /* ---------------------------------------------------------- 网页嗅探 */

    private val mediaUrlRegex = Regex(
        """https?://[^\s"'<>\\]+?\.(?:m3u8|mp4|flv|mkv|ts)(?:\?[^\s"'<>\\]*)?""",
        RegexOption.IGNORE_CASE,
    )

    private val relativeMediaRegex = Regex(
        """["']([^"'<>\\\s]{0,300}?\.(?:m3u8|mp4))(?:\?[^"'<>\\\s]*)["']""",
        RegexOption.IGNORE_CASE,
    )

    /**
     * 轻量网页嗅探：拉取 HTML/JSON，提取页面里出现的 m3u8 / mp4 直链。
     *
     * 不是完整的浏览器环境（不执行 JS），但覆盖「播放地址直接写在页面/接口响应里」
     * 这一类 parse=1 源；找不到时返回 null，由调用方给出明确错误。
     */
    /**
     * 先做便宜的 HTTP 文本嗅探；失败且页面是 http(s) 时，再用隐藏 WebView 执行 JS 兜底。
     * WebView 有约 14s 上限，只会在「普通嗅探已经失败」的路径上发生。
     */
    private suspend fun sniffPlayableOrWeb(
        pageUrl: String,
        requestHeaders: Map<String, String>,
    ): PlayResult? {
        sniffPlayable(pageUrl, requestHeaders)?.let { return it }
        if (!pageUrl.startsWith("http", ignoreCase = true)) return null
        val userAgent = requestHeaders.entries
            .firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }
            ?.value
        val webUrl = DesktopWebSniffer.sniff(pageUrl, userAgent) ?: return null
        AppLog.i("echo-desktop web-sniff ok " + webUrl.take(120))
        return PlayResult(webUrl, requestHeaders, webUrl.contains(".m3u8", ignoreCase = true))
    }

    private suspend fun sniffPlayable(pageUrl: String, requestHeaders: Map<String, String>): PlayResult? {
        if (!pageUrl.startsWith("http", ignoreCase = true)) return null
        val page = runCatching {
            Http.get(pageUrl, siteClient) {
                headers(sniffHeaders(requestHeaders, pageUrl))
            }
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: return null
        val unescaped = page
            .replace("\\/", "/")
            .replace("\\u002F", "/", ignoreCase = true)
            .replace("&amp;", "&")
        val candidates = ArrayList<String>()
        mediaUrlRegex.findAll(unescaped).forEach { candidates.add(it.value) }
        relativeMediaRegex.findAll(unescaped).forEach { match ->
            absoluteUrl(pageUrl, match.groupValues[1])?.let { candidates.add(it) }
        }
        val media = pickMedia(candidates) ?: return null
        AppLog.i("echo-desktop sniff ok page=" + pageUrl.take(80) + " media=" + media.take(120))
        return PlayResult(
            url = media,
            headers = sniffHeaders(requestHeaders, pageUrl),
            isHls = media.contains(".m3u8", ignoreCase = true),
        )
    }

    private fun sniffHeaders(headers: Map<String, String>, pageUrl: String): Map<String, String> {
        val merged = LinkedHashMap(headers)
        if (merged.keys.none { it.equals("Referer", ignoreCase = true) }) {
            merged["Referer"] = pageUrl
        }
        if (merged.keys.none { it.equals("User-Agent", ignoreCase = true) }) {
            merged["User-Agent"] = DEFAULT_UA
        }
        return merged
    }

    /** 优先 m3u8、再 mp4；带清晰度/主播放列表关键字的优先，过滤广告/预告。 */
    private fun pickMedia(candidates: List<String>): String? = candidates
        .distinct()
        .filterNot {
            it.contains("advert", ignoreCase = true) ||
                it.contains("trailer", ignoreCase = true) ||
                it.contains("sample", ignoreCase = true)
        }
        .maxByOrNull { score(it) }

    private fun score(url: String): Int {
        var score = 0
        if (url.contains(".m3u8", ignoreCase = true)) score += 100
        if (url.contains(".mp4", ignoreCase = true)) score += 60
        for (quality in listOf("1080", "720", "540", "480")) {
            if (url.contains(quality)) {
                score += 10
                break
            }
        }
        if (url.contains("index", ignoreCase = true) || url.contains("playlist", ignoreCase = true)) {
            score += 5
        }
        return score
    }

    private fun absoluteUrl(pageUrl: String, raw: String): String? =
        runCatching { java.net.URI(pageUrl).resolve(raw).toString() }.getOrNull()

    /** 播放头（result.header）与站点 header 合并，站点配置兜底；key 忽略大小写去重（重复 UA 会被服务器拒）。 */
    private fun mergedHeaders(source: SourceBean, playHeaders: Map<String, String>): Map<String, String> =
        mergePlayHeaders(playHeaders, source.header.orEmpty())

    /**
     * 取 `url` 字段：可能是字符串，也可能是数组。
     *
     * 数组是 TVBox 的多线路写法，两种形态都存在：`["线路名","地址",…]`（B 站系 jar 就是这种）
     * 与纯地址列表。这里只取第一条「像地址」的元素，其余线路暂不暴露。
     */
    private fun JsonObject.playUrlField(): String {
        val element = get("url") ?: return ""
        if (element.isJsonPrimitive) return str("url").orEmpty()
        if (!element.isJsonArray) return ""
        for (item in element.asJsonArray) {
            val text = item.takeIf { it.isJsonPrimitive }?.asString?.trim().orEmpty()
            if (text.isEmpty()) continue
            if (text.startsWith("http", ignoreCase = true) ||
                text.startsWith("proxy://", ignoreCase = true) ||
                text.startsWith("video://", ignoreCase = true) ||
                text.startsWith("pics://", ignoreCase = true) ||
                (text.startsWith("[") && text.endsWith("]"))
            ) {
                return text
            }
        }
        return ""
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

        /**
         * 合并播放头与站点 header：先出现的胜出（播放头 > 站点配置），
         * key 忽略大小写去重，空 key 丢弃，末尾补一个差异化的默认 UA 兜底。
         *
         * 为什么必须去重：站点写 `User-Agent`、解析接口回 `user-agent` 时，
         * OkHttp/mpv 会同时发出两个同名头，部分 CDN 直接 400。
         */
        internal fun mergePlayHeaders(
            playHeaders: Map<String, String>,
            siteHeaders: Map<String, String>,
            defaultUserAgent: String = DEFAULT_UA,
        ): Map<String, String> {
            val merged = LinkedHashMap<String, String>()
            fun putUnique(key: String, value: String) {
                if (key.isBlank()) return
                val existing = merged.keys.firstOrNull { it.equals(key, ignoreCase = true) }
                if (existing == null) merged[key] = value
            }
            playHeaders.forEach { (key, value) -> putUnique(key, value) }
            siteHeaders.forEach { (key, value) -> putUnique(key, value) }
            // mpv 需要一个 UA 兜底（部分站点校验 Referer/UA）
            putUnique("User-Agent", defaultUserAgent)
            return merged
        }
    }
}
