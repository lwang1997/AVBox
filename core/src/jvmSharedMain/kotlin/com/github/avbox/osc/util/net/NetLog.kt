package com.github.avbox.osc.util.net

import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.KV
import com.github.avbox.osc.util.KVKeys
import com.google.gson.JsonArray
import com.google.gson.JsonObject

import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

import okhttp3.Headers
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Response

/**
 * 局域网调试面板（`/netlog`）的数据源：网络请求 + 站点调用事件。
 *
 * 只保留最近 [MAX_ENTRIES] 条，不落盘。[NetLogInterceptor] 挂在共享 OkHttpClient 上，
 * 宿主侧所有 HTTP（源加载、详情、播放、体检等）都会经过；站点层（`SiteHealthChecker`）
 * 另外写入 `event` 行，说明「哪个站点、在做什么、结果如何」。
 *
 * 站点归属靠 [SiteTag]：请求构建时由 [HttpRequest.site] 写进 Request tag；同步请求
 * （`execute()`）的拦截器跑在调用线程上，因此也能回退读 [currentSite]。
 * 源脚本自己 new 出来的 OkHttpClient 不经过共享客户端，不在统计范围内。
 */
object NetLog {

    /** 分类：普通网络请求。 */
    const val TAG_NET = "net"

    /** 分类：站点调用（接口请求 / 爬虫事件）。 */
    const val TAG_SOURCE = "source"

    /** 分类：媒体流（m3u8 / mp4 / ts …）。 */
    const val TAG_PLAYER = "player"

    const val LEVEL_INFO = "info"
    const val LEVEL_WARN = "warn"
    const val LEVEL_ERROR = "error"

    const val KIND_REQUEST = "req"
    const val KIND_EVENT = "event"

    /** 采集开关的默认值（前提是「日志记录」总开关已打开）。 */
    private const val DEFAULT_ENABLED = true

    /** 一条日志（请求摘要或站点事件）。URL 已脱敏（敏感查询参数打码）。 */
    class Entry(
        val seq: Long,
        val time: Long,
        val kind: String,
        val tag: String,
        val level: String,
        val site: String,
        val siteName: String,
        val method: String,
        val url: String,
        val host: String,
        val path: String,
        val status: Int,
        val costMs: Long,
        val size: Long,
        val mime: String,
        /** 请求头（敏感头已打码，多行）。 */
        val reqHeaders: String,
        /** 响应头（敏感头已打码，多行）。 */
        val respHeaders: String,
        /** 响应体预览（仅文本、体积可控时采集；不消费原始响应）。 */
        val preview: String,
        val protocol: String,
        val redirects: Int,
        val reqSize: Long,
        val error: String,
        val text: String,
    )

    /** 请求的站点归属；放在 OkHttp `Request` tag 上跨线程传递。 */
    class SiteTag(val key: String, val name: String)

    private const val MAX_ENTRIES = 600
    private const val URL_MAX = 600
    private const val TEXT_MAX = 400
    private const val HEADERS_MAX = 800
    private const val PREVIEW_MAX = 2500
    private const val MASK = "***"

    /** 命中这些名字的查询参数值不落到日志里（面板可能被同网段的人看到）。 */
    private val SENSITIVE_KEYS = arrayOf(
        "token", "access_token", "refresh_token", "id_token",
        "key", "apikey", "api_key", "appkey", "sign", "signature",
        "auth", "authorization", "cookie", "ck", "ticket", "session", "sessionid",
        "pass", "password", "pwd", "secret",
    )

    /** 媒体流的后缀：播放请求在面板里单独归一类，方便看「站点给的地址能不能拉」。 */
    private val MEDIA_SUFFIX = Regex(
        "\\.(m3u8|mp4|flv|mkv|ts|mp3|m4a|aac|webm)([?#]|$)",
        RegexOption.IGNORE_CASE,
    )

    private val lock = Any()
    private val ring = ArrayDeque<Entry>()
    private var seq = 0L

    private val siteContext = ThreadLocal<SiteTag?>()

    @Volatile
    private var switchState: Boolean? = null

    /**
     * 记录开关：页面上的显式开关（默认开）与「日志记录」总开关 [AppLog.isLogEnabled] 同时为真才采集。
     *
     * 总开关关闭时设置页的「日志记录」入口本身就是隐藏的，此时再后台记录没有意义；
     * 在面板里关掉后则保持关闭（持久化到 [KVKeys.NET_LOG_ENABLED]）。
     */
    var enabled: Boolean
        get() = switchEnabled() && AppLog.isLogEnabled()
        set(value) {
            switchState = value
            try {
                KV.put(KVKeys.NET_LOG_ENABLED, value)
            } catch (ignored: Throwable) {
                // KV 未就绪（极早期启动 / 测试）时只在内存里生效，不影响业务
            }
        }

    private fun switchEnabled(): Boolean {
        switchState?.let { return it }
        val loaded = try {
            KV.get(KVKeys.NET_LOG_ENABLED, DEFAULT_ENABLED)
        } catch (ignored: Throwable) {
            DEFAULT_ENABLED
        }
        switchState = loaded
        return loaded
    }

    fun toggle(): Boolean {
        val next = !enabled
        enabled = next
        return next
    }

    /** 当前线程绑定的站点（没有归属时为 null）。 */
    fun currentSite(): SiteTag? = siteContext.get()

    /**
     * 在一段**同步**代码里绑定站点归属：期间的请求与事件都会带上该站点。
     * 不要用它包挂起函数 —— 恢复时可能换线程，ThreadLocal 会留在原线程上串味。
     */
    fun <T> withSite(key: String?, name: String? = null, block: () -> T): T {
        if (key.isNullOrEmpty()) return block()
        val previous = siteContext.get()
        siteContext.set(SiteTag(key, name.orEmpty()))
        return try {
            block()
        } finally {
            if (previous == null) siteContext.remove() else siteContext.set(previous)
        }
    }

    fun record(
        method: String,
        url: String,
        status: Int,
        costMs: Long,
        size: Long,
        mime: String,
        error: String,
        site: SiteTag? = null,
        reqHeaders: String = "",
        respHeaders: String = "",
        preview: String = "",
        protocol: String = "",
        redirects: Int = 0,
        reqSize: Long = -1L,
    ) {
        if (!enabled) return
        try {
            val safe = sanitize(url)
            val parsed = safe.toHttpUrlOrNull()
            val owner = site ?: currentSite()
            add(
                Entry(
                    seq = 0,
                    time = System.currentTimeMillis(),
                    kind = KIND_REQUEST,
                    tag = requestTag(safe, owner),
                    level = requestLevel(status, error),
                    site = owner?.key.orEmpty(),
                    siteName = owner?.name.orEmpty(),
                    method = method,
                    url = safe,
                    host = parsed?.host ?: "",
                    path = parsed?.encodedPath ?: safe,
                    status = status,
                    costMs = costMs,
                    size = size,
                    mime = mime,
                    reqHeaders = clamp(reqHeaders, HEADERS_MAX),
                    respHeaders = clamp(respHeaders, HEADERS_MAX),
                    preview = clamp(preview, PREVIEW_MAX),
                    protocol = protocol,
                    redirects = redirects,
                    reqSize = reqSize,
                    error = error,
                    text = "",
                ),
            )
        } catch (ignored: Throwable) {
            // 日志失败不能影响业务请求
        }
    }

    /**
     * 写一条站点/流程事件（不是 HTTP 请求）。[site] 不传时取当前线程绑定；
     * [siteName] 不传且显式给了 [site] 时留空，由页面回退显示 key。
     */
    fun event(
        tag: String,
        text: String,
        level: String = LEVEL_INFO,
        site: String? = null,
        siteName: String? = null,
    ) {
        if (!enabled) return
        try {
            val context = currentSite()
            add(
                Entry(
                    seq = 0,
                    time = System.currentTimeMillis(),
                    kind = KIND_EVENT,
                    tag = tag,
                    level = level,
                    site = site ?: context?.key.orEmpty(),
                    siteName = when {
                        siteName != null -> siteName
                        site != null -> ""
                        else -> context?.name.orEmpty()
                    },
                    method = "",
                    url = "",
                    host = "",
                    path = "",
                    status = 0,
                    costMs = 0,
                    size = -1,
                    mime = "",
                    reqHeaders = "",
                    respHeaders = "",
                    preview = "",
                    protocol = "",
                    redirects = 0,
                    reqSize = -1L,
                    error = "",
                    text = truncateText(text),
                ),
            )
        } catch (ignored: Throwable) {
            // 同上：日志失败不影响业务
        }
    }

    private fun add(entry: Entry) {
        synchronized(lock) {
            seq += 1
            if (ring.size >= MAX_ENTRIES) ring.removeFirst()
            ring.addLast(
                Entry(
                    seq = seq,
                    time = entry.time,
                    kind = entry.kind,
                    tag = entry.tag,
                    level = entry.level,
                    site = entry.site,
                    siteName = entry.siteName,
                    method = entry.method,
                    url = entry.url,
                    host = entry.host,
                    path = entry.path,
                    status = entry.status,
                    costMs = entry.costMs,
                    size = entry.size,
                    mime = entry.mime,
                    reqHeaders = entry.reqHeaders,
                    respHeaders = entry.respHeaders,
                    preview = entry.preview,
                    protocol = entry.protocol,
                    redirects = entry.redirects,
                    reqSize = entry.reqSize,
                    error = entry.error,
                    text = entry.text,
                ),
            )
        }
    }

    /** 取 [since] 之后的新条目（最多 [limit] 条，取尾部）。 */
    fun snapshot(since: Long, limit: Int = MAX_ENTRIES): List<Entry> {
        synchronized(lock) {
            val out = ArrayList<Entry>()
            for (entry in ring) {
                if (entry.seq > since) out.add(entry)
            }
            if (out.size <= limit) return out
            return out.subList(out.size - limit, out.size)
        }
    }

    fun size(): Int = synchronized(lock) { ring.size }

    fun lastSeq(): Long = synchronized(lock) { seq }

    fun clear() {
        synchronized(lock) { ring.clear() }
    }

    /**
     * 增量快照：[since] 为上次拿到的 `lastSeq`。页面每 1 秒带一次该值轮询，
     * 避免 600 条日志反复回传。
     */
    fun json(since: Long, limit: Int = MAX_ENTRIES): String {
        val items = snapshot(since, limit)
        val clock = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
        val root = JsonObject()
        root.addProperty("now", System.currentTimeMillis())
        root.addProperty("lastSeq", lastSeq())
        root.addProperty("total", size())
        root.addProperty("count", items.size)
        root.addProperty("enabled", enabled)
        val array = JsonArray()
        for (entry in items) {
            val item = JsonObject()
            item.addProperty("seq", entry.seq)
            item.addProperty("time", entry.time)
            item.addProperty("clock", clock.format(Date(entry.time)))
            item.addProperty("kind", entry.kind)
            item.addProperty("tag", entry.tag)
            item.addProperty("level", entry.level)
            item.addProperty("site", entry.site)
            item.addProperty("siteName", entry.siteName)
            item.addProperty("method", entry.method)
            item.addProperty("url", entry.url)
            item.addProperty("host", entry.host)
            item.addProperty("path", entry.path)
            item.addProperty("status", entry.status)
            item.addProperty("ms", entry.costMs)
            item.addProperty("size", entry.size)
            item.addProperty("mime", entry.mime)
            item.addProperty("reqHeaders", entry.reqHeaders)
            item.addProperty("respHeaders", entry.respHeaders)
            item.addProperty("preview", entry.preview)
            item.addProperty("protocol", entry.protocol)
            item.addProperty("redirects", entry.redirects)
            item.addProperty("reqSize", entry.reqSize)
            item.addProperty("error", entry.error)
            item.addProperty("text", entry.text)
            array.add(item)
        }
        root.add("items", array)
        return root.toString()
    }

    /** 去掉查询串里的敏感值，并截断超长 URL。 */
    fun sanitize(raw: String): String {
        if (raw.isEmpty()) return ""
        val url = raw.toHttpUrlOrNull() ?: return truncate(raw)
        if (url.querySize == 0) return truncate(url.toString())
        val builder = url.newBuilder()
        val masked = HashSet<String>()
        for (index in 0 until url.querySize) {
            val name = url.queryParameterName(index)
            if (isSensitive(name) && masked.add(name)) {
                builder.setQueryParameter(name, MASK)
            }
        }
        return truncate(builder.build().toString())
    }

    private fun requestTag(url: String, site: SiteTag?): String = when {
        site != null -> TAG_SOURCE
        MEDIA_SUFFIX.containsMatchIn(url) -> TAG_PLAYER
        else -> TAG_NET
    }

    private fun requestLevel(status: Int, error: String): String = when {
        error.isNotEmpty() || status <= 0 || status >= 400 -> LEVEL_ERROR
        status >= 300 -> LEVEL_WARN
        else -> LEVEL_INFO
    }

    private fun isSensitive(name: String): Boolean {
        val lower = name.lowercase(Locale.US)
        for (key in SENSITIVE_KEYS) {
            if (lower == key || lower.endsWith("_" + key)) return true
        }
        return false
    }

    private fun truncate(value: String): String {
        return if (value.length <= URL_MAX) value else value.take(URL_MAX) + "…"
    }

    private fun truncateText(value: String): String {
        return if (value.length <= TEXT_MAX) value else value.take(TEXT_MAX) + "…"
    }

    private fun clamp(value: String, max: Int): String {
        if (value.isEmpty()) return ""
        val trimmed = value.trim()
        return if (trimmed.length <= max) trimmed else trimmed.take(max) + "…"
    }
}

/**
 * 记录请求到 [NetLog] 的 OkHttp 拦截器。
 *
 * 只做「看一眼」：不改请求、不改响应、不消费响应体（预览用 [Response.peekBody]）；
 * 异常按原样抛出，异常语义与不加拦截器一致。
 */
class NetLogInterceptor : Interceptor {

    private val previewBytes = 3000L

    override fun intercept(chain: Interceptor.Chain): Response {
        if (!NetLog.enabled) return chain.proceed(chain.request())
        val request = chain.request()
        val site = request.tag(NetLog.SiteTag::class.java)
        val started = System.nanoTime()
        val reqHeaders = headersText(request.headers)
        val reqSize = request.body?.contentLength() ?: -1L
        return try {
            val response = chain.proceed(request)
            NetLog.record(
                method = request.method,
                url = request.url.toString(),
                status = response.code,
                costMs = elapsedMs(started),
                size = response.body.contentLength(),
                mime = response.header("Content-Type").orEmpty().substringBefore(';').trim(),
                error = "",
                site = site,
                reqHeaders = reqHeaders,
                respHeaders = headersText(response.headers),
                preview = previewOf(response),
                protocol = response.protocol.name,
                redirects = redirectsOf(response),
                reqSize = reqSize,
            )
            response
        } catch (th: Throwable) {
            NetLog.record(
                method = request.method,
                url = request.url.toString(),
                status = 0,
                costMs = elapsedMs(started),
                size = -1L,
                mime = "",
                error = th.javaClass.simpleName + (th.message?.let { ": " + it } ?: ""),
                site = site,
                reqHeaders = reqHeaders,
                reqSize = reqSize,
            )
            throw th
        }
    }

    /** 请求/响应头转多行文本；Cookie、Authorization 这类保密头直接打码。 */
    private fun headersText(headers: Headers): String {
        if (headers.size == 0) return ""
        val builder = StringBuilder()
        for (index in 0 until headers.size) {
            val name = headers.name(index)
            if (builder.isNotEmpty()) builder.append('\n')
            builder.append(name).append(": ")
            builder.append(if (isSensitiveHeader(name)) "***" else headers.value(index))
        }
        return builder.toString()
    }

    private fun isSensitiveHeader(name: String): Boolean {
        val lower = name.lowercase(Locale.US)
        return lower == "cookie" || lower == "set-cookie" ||
            lower == "authorization" || lower == "proxy-authorization" ||
            lower == "token" || lower == "x-token" || lower == "x-api-key" ||
            lower == "x-auth-token" || lower == "x-access-token"
    }

    /**
     * 响应体预览：只取文本类、体积可控的响应，读前 1.5KB（`peekBody` 不消费原 body）。
     *
     * 跳过未知长度（直播流/分片）和大文件，避免为了看日志把播放卡住。
     */
    private fun previewOf(response: Response): String {
        if (response.code !in 200..399) return ""
        val length = response.body.contentLength()
        if (length > 512L * 1024) return ""
        val mime = response.header("Content-Type").orEmpty().lowercase(Locale.US)
        val structural = mime.contains("json") || mime.contains("xml") || mime.contains("html")
        val textual = mime.isEmpty() || structural || mime.contains("text") || mime.contains("javascript") ||
            mime.contains("x-www-form-urlencoded")
        if (!textual) return ""
        // 长度未知（chunked）时只读结构化文本；直播流/分片这类未知长度的纯文本不预读，避免卡播放
        if (length < 0L && !structural) return ""
        return try {
            response.peekBody(previewBytes).string()
        } catch (ignored: Throwable) {
            ""
        }
    }

    private fun redirectsOf(response: Response): Int {
        var count = 0
        var prior = response.priorResponse
        while (prior != null) {
            count += 1
            prior = prior.priorResponse
        }
        return count
    }

    private fun elapsedMs(startedNanos: Long): Long = (System.nanoTime() - startedNanos) / 1_000_000L
}
