package com.github.avbox.desktop.danmaku

import com.github.avbox.osc.util.AppLog
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.util.concurrent.Executors

/**
 * 5266 端口：**替代 jar 内置的 `pvideo` 二进制**。
 *
 * spider.jar 的 `Init.init` 会下载并执行 `pvideo-<abi> -port 5266`，
 * 手机端「线路自带弹幕」（`play` 返回的 `do=appdanmu` 地址）全靠它出数据。
 * 但 `pvideo` 只有 Android/Linux ELF——`pvideo-x86_64` 也是 Linux 的，
 * Windows 加载不了，所以桌面端 `Danmu.AppDanmu` 三条检索线全空。
 *
 * 这里用桌面已有的弹幕 API 实现同样的端点，让 jar 的原生逻辑原样跑通：
 *
 * | 端点 | jar 调用方 | 对返回的要求（反编译所得） |
 * |---|---|---|
 * | `/danmu/auto?name=&episode=&format=xml` | `getDanmuFrom5266` | 文本里必须出现 `<d` 与 `</d>` |
 * | `/danmu/search?keywords=` | `Danmaku(Map)` | JSON `{"平台":[{"vod_name","platform","count"}]}` |
 * | `/danmu?name=` | `Danmu(Map)` | XML |
 * | `/danmu/get?url=&format=xml` | `formatDanmuUrl2` | XML |
 *
 * XML 必须带 `<?xml ...?>` 声明：`formatDanmuUrl2` 只有见到这个前缀才原样放行，
 * 否则会把内容当成地址再转一次。
 *
 * **故意不实现的两个 pvideo 端点**（见 `skill/avbox-desktop-jar-compat-plan.md` §4.2）：
 *
 * - `/api/ping`（返回 `ok`）：jar 用它判断「Go 代理是否在线」。桌面回 ok 会让
 *   `merge/F/a` 把网盘地址改写成 `http://127.0.0.1:5266?url=…&thread=…`，
 *   而多线程拉流在桌面是由 `DesktopPanStream`（`/panstream/<token>`）实现的，
 *   5266 上没有这个代理 → 播放必然失败。保持 404，jar 才会落到 `do=pan` 的 Java 分支；
 * - `/alllive/…`（直播聚合后端，含 `ws://…/alllive/danmaku/ws`）：pvideo 里是一整套
 *   各直播平台的后端，桌面不实现；`ALLLive` 源在桌面表现为「列表为空」，不做假数据。
 */
object DesktopDanmuServer {

    private const val PORT = 5266

    @Volatile
    private var server: HttpServer? = null

    /** 启动失败（多为 5266 被占用）后不再重试，弹幕回落到直接搜索。 */
    @Volatile
    private var startFailed = false

    private val lock = Any()

    /** 幂等启动；返回 false 表示端口不可用（调用方应直接走搜索兜底）。 */
    fun ensure(): Boolean {
        server?.let { return true }
        if (startFailed) return false
        synchronized(lock) {
            server?.let { return true }
            if (startFailed) return false
            return try {
                val s = HttpServer.create(InetSocketAddress("127.0.0.1", PORT), 8)
                s.executor = Executors.newFixedThreadPool(4) { r ->
                    Thread(r, "avbox-danmu-5266").apply { isDaemon = true }
                }
                s.createContext("/danmu") { exchange -> route(exchange) }
                s.start()
                server = s
                AppLog.i("echo-desktop danmu server 127.0.0.1:$PORT 已启动（替代 jar 的 pvideo）")
                true
            } catch (t: Throwable) {
                startFailed = true
                AppLog.e("echo-desktop danmu server 启动失败（5266 被占用？），改用直接搜索兜底", t)
                false
            }
        }
    }

    fun stop() {
        synchronized(lock) {
            runCatching { server?.stop(0) }
            server = null
            startFailed = false
        }
    }

    /* ------------------------------------------------------------- 路由 */

    private fun route(exchange: HttpExchange) {
        val path = exchange.requestURI.path.orEmpty()
        val query = query(exchange.requestURI.rawQuery)
        try {
            when {
                path.endsWith("/danmu/search") -> {
                    val json = searchJson(query)
                    AppLog.i("echo-desktop 5266 search keywords=" + query["keywords"] + " len=" + json.length)
                    reply(exchange, 200, "application/json; charset=utf-8", json)
                }
                path.endsWith("/danmu/get") -> {
                    val xml = getXml(query).orEmpty()
                    AppLog.i("echo-desktop 5266 get url=" + query["url"]?.take(80) + " xml=" + xml.length)
                    reply(exchange, 200, "application/xml; charset=utf-8", xml)
                }
                else -> {
                    // /danmu/auto 与 /danmu 都按「剧名 + 集号」搜
                    val xml = autoXml(query).orEmpty()
                    AppLog.i(
                        "echo-desktop 5266 auto name=" + query["name"] +
                            " episode=" + query["episode"] + " xml=" + xml.length,
                    )
                    reply(exchange, 200, "application/xml; charset=utf-8", xml)
                }
            }
        } catch (t: Throwable) {
            AppLog.e("echo-desktop 5266 error path=" + path, t)
            runCatching { reply(exchange, 500, "text/plain; charset=utf-8", "") }
        } finally {
            runCatching { exchange.close() }
        }
    }

    /* --------------------------------------------------------- 三个端点 */

    /** `/danmu/auto?name=&episode=`：按剧名 + 集号取弹幕，转成 jar 认的 B 站 XML。 */
    private fun autoXml(query: Map<String, String>): String? {
        val name = query["name"]?.trim().orEmpty()
        if (name.isEmpty()) return null
        // pvideo 的 episode 是「站点算出来的集号」：>0 才算有效，0 表示站点没抽到集号
        //（见 pycacheduoduozhuiju.py：默认值就是 0），此时不按集过滤。
        val episode = query["episode"]?.toIntOrNull()?.takeIf { it > 0 }?.toString().orEmpty()
        val comment = DesktopDanmaku.searchCommentJson(name, episode) ?: return null
        return DesktopDanmaku.commentToXml(comment)
    }

    /** `/danmu/get?url=`：地址可能是 `vodurl://` / `vodid://` 包装过的，解包后直取。 */
    private fun getXml(query: Map<String, String>): String? {
        val raw = query["url"]?.trim().orEmpty()
        if (raw.isEmpty()) return null
        val real = raw.removePrefix("vodurl://").removePrefix("vodid://")
        if (!real.startsWith("http", ignoreCase = true)) return null
        val body = DesktopDanmaku.fetchText(real) ?: return null
        // 已经是 XML 就原样给；否则当成 comment JSON 转
        return if (body.trimStart().startsWith("<")) body else DesktopDanmaku.commentToXml(body)
    }

    /**
     * `/danmu/search?keywords=`：`Danmaku(Map)` 遍历顶层每个数组，
     * 元素取 `vod_name` / `platform` / `count`，所以按平台分组。
     */
    private fun searchJson(query: Map<String, String>): String {
        val keyword = query["keywords"]?.trim().orEmpty()
        if (keyword.isEmpty()) return "{}"
        val body = DesktopDanmaku.searchEpisodesJson(keyword) ?: return "{}"
        return DesktopDanmaku.episodesToPlatformJson(body)
    }

    /* ------------------------------------------------------------- 工具 */

    private fun reply(exchange: HttpExchange, code: Int, mime: String, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        exchange.responseHeaders.add("Content-Type", mime)
        exchange.sendResponseHeaders(code, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
    }

    private fun query(raw: String?): Map<String, String> {
        if (raw.isNullOrEmpty()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        raw.split('&').forEach { pair ->
            if (pair.isEmpty()) return@forEach
            val key = decode(pair.substringBefore('='))
            val value = decode(pair.substringAfter('=', ""))
            if (key.isNotEmpty()) out[key] = value
        }
        return out
    }

    private fun decode(text: String): String =
        runCatching { URLDecoder.decode(text, "UTF-8") }.getOrDefault(text)
}
