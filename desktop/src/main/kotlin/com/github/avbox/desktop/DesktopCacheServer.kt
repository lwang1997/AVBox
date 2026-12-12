package com.github.avbox.desktop

import com.github.avbox.desktop.data.DesktopMediaState
import com.github.avbox.osc.sourcedata.ProxyPayload
import com.github.avbox.osc.util.AppLog
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.Closeable
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.concurrent.Executors

class DesktopCacheServer(
    private val root: File,
    private val preferredPort: Int = DEFAULT_PORT,
    /**
     * `/file/<相对路径>` 的根目录：手机端 TVBox 的本地文件服务就是这么放的
     * （源配置里出现的 `http://127.0.0.1:9978/file/TVBox/bili_cookie.txt`）。
     */
    private val fileRoot: File = File(root.parentFile ?: root, "file"),
) : Closeable {

    /** 常驻实例（见 [DesktopLocalServer]）：不随 py 进程关闭而停，9978 一直可用。 */
    @Volatile
    var shared: Boolean = false

    private val lock = Any()

    private val proxyCacheLock = Any()

    private val proxyCache = object : LinkedHashMap<String, ProxyPayload>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ProxyPayload>): Boolean = size > PROXY_CACHE_ENTRIES
    }

    private var server: HttpServer? = null

    @Volatile
    var port: Int = 0
        private set

    @Volatile
    var proxy: ((Map<String, String>) -> ProxyPayload?)? = null

    /**
     * `/proxy?do=…` 的 jar 直通（spider.jar 的 `Proxy.proxy`）。
     *
     * 对齐手机端 `ProxyEntry.proxyLocal`：`do` 命中不了 py/js 的一律交给 jar，
     * `ck`／`acfun`／`biliys`／`kugou`／`hxq`／`czsp`／`wallpaper`／`tzPic`／
     * `xbpq`／`parseWeb`／`push`／`pan` 都由 jar 自己分发，桌面不再挨个实现。
     * 返回 jar 原始 `[status, mime, InputStream|ByteArray, headers]`。
     */
    @Volatile
    var jarProxy: ((Map<String, String>) -> Array<Any?>?)? = null

    /**
     * `/panstream/<token>` 的处理者（见 [com.github.avbox.desktop.data.DesktopPanStream]）：
     * 网盘直链的分段代理，给播放器一个本地地址，由桌面端向上游发有界 Range。
     */
    @Volatile
    var panStream: ((HttpExchange, String) -> Unit)? = null

    fun start(): Int {
        if (server != null) return port
        root.mkdirs()
        fileRoot.mkdirs()
        val bindAddress = InetSocketAddress(InetAddress.getLoopbackAddress(), preferredPort)
        val instance = try {
            HttpServer.create(bindAddress, 0)
        } catch (th: Exception) {
            HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        }
        instance.createContext("/cache") { exchange -> handle(exchange) }
        instance.createContext("/file") { exchange -> handleFile(exchange) }
        instance.createContext("/media") { exchange -> handleMedia(exchange) }
        instance.createContext("/panstream") { exchange -> handlePanStream(exchange) }
        instance.createContext("/") { exchange -> handleProxy(exchange) }
        instance.executor = Executors.newFixedThreadPool(SERVER_THREADS) { runnable ->
            Thread(runnable, "desktop-cache").apply { isDaemon = true }
        }
        instance.start()
        server = instance
        port = instance.address.port
        // 源配置把 9978 写死在 ext 里，换了端口这些地址就连不上，必须显式叫出来
        if (preferredPort != 0 && port != preferredPort) {
            AppLog.e(TAG, "端口 $preferredPort 被占用，实际绑定 $port；源里写死的 127.0.0.1:$preferredPort 将不可用")
        }
        return port
    }

    fun baseUrl(): String = "http://127.0.0.1:$port"

    /** 本地文件服务的根地址，路径拼接规则与手机端一致：`/file/<相对路径>`。 */
    fun fileBaseUrl(): String = "http://127.0.0.1:$port/file"

    fun fileRoot(): File = fileRoot

    override fun close() {
        // 常驻实例归 DesktopLocalServer 管，py 进程重启不能把它关掉
        if (shared) return
        server?.stop(0)
        server = null
    }

    /* ---------------------------------------------------------- /file 静态文件 */

    /**
     * 给源脚本用的本地文件服务：`GET /file/<相对路径>` → [fileRoot] 下的文件。
     *
     * 只读、只认根目录以内的路径（canonicalFile 比对，挡 `../`），支持 HEAD 与单段 Range
     * （播放本地大文件时播放器会发 Range）。
     */
    private fun handleFile(exchange: HttpExchange) {
        try {
            val rawPath = exchange.requestURI.path.orEmpty()
            val suffix = rawPath.removePrefix("/file").trimStart('/')
            if (suffix.isEmpty()) {
                respondPlain(exchange, 404, "file service: GET /file/<相对路径>，根目录 " + fileRoot.absolutePath)
                return
            }
            val decoded = decode(suffix)
            val base = fileRoot.canonicalFile
            val target = File(base, decoded).canonicalFile
            if (target != base && !target.path.startsWith(base.path + File.separator)) {
                AppLog.e(TAG, "file 越权请求已拦截: " + decoded)
                respondPlain(exchange, 403, "forbidden")
                return
            }
            if (!target.isFile) {
                AppLog.i("echo-desktop file-miss: " + decoded + " root=" + base.absolutePath)
                respondPlain(exchange, 404, "not found: " + decoded)
                return
            }
            serveFile(exchange, target)
            AppLog.i("echo-desktop file " + decoded + " " + target.length() + "B")
        } catch (th: Throwable) {
            AppLog.e(TAG, "file response failed", th)
        } finally {
            exchange.close()
        }
    }

    private fun serveFile(exchange: HttpExchange, file: File) {
        val length = file.length()
        val head = exchange.requestMethod.equals("HEAD", ignoreCase = true)
        exchange.responseHeaders.add("Content-Type", mimeOf(file))
        exchange.responseHeaders.add("Accept-Ranges", "bytes")
        exchange.responseHeaders.add("Cache-Control", "public, max-age=60")
        val range = parseRange(exchange.requestHeaders.getFirst("Range"), length)
        if (range == null) {
            exchange.sendResponseHeaders(200, if (head) -1 else length)
            if (head) return
            file.inputStream().use { input ->
                exchange.responseBody.use { output -> input.copyTo(output) }
            }
            return
        }
        val (start, end) = range
        val count = end - start + 1
        exchange.responseHeaders.add("Content-Range", "bytes " + start + "-" + end + "/" + length)
        exchange.sendResponseHeaders(206, if (head) -1 else count)
        if (head) return
        java.io.RandomAccessFile(file, "r").use { raf ->
            raf.seek(start)
            exchange.responseBody.use { output ->
                val buffer = ByteArray(64 * 1024)
                var remaining = count
                while (remaining > 0) {
                    val read = raf.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                    if (read <= 0) break
                    output.write(buffer, 0, read)
                    remaining -= read
                }
            }
        }
    }

    /** 只支持单段 `bytes=a-b` / `bytes=a-` / `bytes=-n`；其余当整文件返回。 */
    private fun parseRange(header: String?, length: Long): Pair<Long, Long>? {
        if (header.isNullOrBlank() || length <= 0) return null
        if (!header.startsWith("bytes=", ignoreCase = true)) return null
        val spec = header.substring(6).substringBefore(',').trim()
        val dash = spec.indexOf('-')
        if (dash < 0) return null
        val startText = spec.substring(0, dash).trim()
        val endText = spec.substring(dash + 1).trim()
        if (startText.isEmpty()) {
            val tail = endText.toLongOrNull() ?: return null
            if (tail <= 0) return null
            return (length - tail).coerceAtLeast(0) to (length - 1)
        }
        val start = startText.toLongOrNull() ?: return null
        if (start >= length) return null
        val end = endText.toLongOrNull()?.coerceAtMost(length - 1) ?: (length - 1)
        if (end < start) return null
        return start to end
    }

    private fun mimeOf(file: File): String = when (file.extension.lowercase()) {
        "txt", "log", "md" -> "text/plain; charset=utf-8"
        "json" -> "application/json; charset=utf-8"
        "js" -> "application/javascript; charset=utf-8"
        "html", "htm" -> "text/html; charset=utf-8"
        "css" -> "text/css; charset=utf-8"
        "xml", "m3u8" -> "application/xml; charset=utf-8"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        "svg" -> "image/svg+xml"
        "mp4" -> "video/mp4"
        "mkv" -> "video/x-matroska"
        "ts" -> "video/mp2t"
        "apk" -> "application/vnd.android.package-archive"
        "zip" -> "application/zip"
        else -> "application/octet-stream"
    }

    /* ------------------------------------------------------- /panstream 分段代理 */

    /**
     * `GET|HEAD /panstream/<token>`：网盘播放地址的分段代理，token 对应一次播放
     * （直链 + 上游 header + 并发数），由 `DesktopPanStream.wrap` 登记。
     */
    private fun handlePanStream(exchange: HttpExchange) {
        try {
            val handler = panStream
            if (handler == null) {
                respondPlain(exchange, 503, "pan stream disabled")
                return
            }
            val token = exchange.requestURI.path.orEmpty()
                .removePrefix("/panstream")
                .trim('/')
            if (token.isEmpty()) {
                respondPlain(exchange, 404, "missing stream token")
                return
            }
            handler(exchange, token)
        } catch (th: Throwable) {
            AppLog.e(TAG, "pan stream failed", th)
        } finally {
            exchange.close()
        }
    }

    private fun handleProxy(exchange: HttpExchange) {
        try {
            val params = LinkedHashMap<String, String>()
            parseQuery(exchange.requestURI.rawQuery, params)
            if (exchange.requestMethod.equals("POST", ignoreCase = true)) {
                parseForm(exchange.requestBody.readBytes().toString(Charsets.UTF_8), params)
            }
            // 路由对齐手机端 `ProxyEntry.proxyLocal`：默认交给 spider.jar 的 Proxy.proxy，
            // 只有明确的 py/js 代理才走脚本桥。这样 `do=ck`（Proxy.getUrl 探端口）和
            // acfun/biliys/kugou/hxq/czsp/wallpaper/tzPic/xbpq/parseWeb/push 全部原生可用。
            val action = params["do"].orEmpty()
            val scriptOnly = action.equals("py", true) || action.equals("js", true)
            if (!scriptOnly) {
                dispatchToJar(exchange, params)?.let { return }
            }
            // jar 的 `Proxy.proxy` 对 `do=ck` 就是回字面量 "ok"；jar 还没加载时也必须答，
            // 否则 `Proxy.getUrl()` 探不到 9978，所有 `do=…` 地址都会带端口 -1。
            if (action.equals("ck", true)) {
                respondPlain(exchange, 200, "ok")
                return
            }
            handleScriptProxy(exchange, params)
        } catch (th: Throwable) {
            AppLog.e(TAG, "proxy response failed", th)
        } finally {
            exchange.close()
        }
    }

    /** 先问 jar：拿到结果就写完响应并返回 true。 */
    private fun dispatchToJar(exchange: HttpExchange, params: Map<String, String>): Unit? {
        val provider = jarProxy ?: return null
        val result = try {
            provider(params)
        } catch (th: Throwable) {
            AppLog.e(TAG, "jar proxy dispatch failed: " + th.message)
            null
        } ?: return null
        writeJarProxy(exchange, result, params)
        return Unit
    }

    /**
     * 把 jar 的 `[status, mime, body, headers]` 写成响应。
     *
     * 手机端是 NanoHTTPD 的 chunked 响应（`RemoteServer.getProxy`）；桌面用 `sendResponseHeaders(code, 0)`
     * 表达 chunked。`ByteArrayInputStream` 这种小包（弹幕 XML / JSON）先读全量，能拿到长度也能进缓存；
     * 其余流一律边读边写，避免把音频/视频整段吃进内存。
     */
    private fun writeJarProxy(exchange: HttpExchange, result: Array<Any?>, params: Map<String, String>) {
        val status = (result.getOrNull(0) as? Int) ?: 200
        val mime = (result.getOrNull(1) as? String).orEmpty().ifEmpty { "application/octet-stream" }
        val code = status.coerceIn(100, 599)
        exchange.responseHeaders.add("Content-Type", mime)
        (result.getOrNull(3) as? Map<*, *>)?.forEach { (k, v) ->
            val name = k as? String ?: return@forEach
            val value = v as? String ?: return@forEach
            if (name.isNotEmpty() && value.isNotEmpty()) exchange.responseHeaders.add(name, value)
        }
        val body = result.getOrNull(2)
        AppLog.d(TAG, "jar proxy do=" + params["do"] + " status=" + code + " mime=" + mime +
            " body=" + (body?.javaClass?.simpleName ?: "null"))
        when (body) {
            null -> exchange.sendResponseHeaders(code, -1)
            is ByteArray -> {
                if (body.isEmpty()) {
                    exchange.sendResponseHeaders(code, -1)
                    return
                }
                exchange.responseHeaders.add("Cache-Control", "public, max-age=3600")
                exchange.sendResponseHeaders(code, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            }
            is String -> {
                val bytes = body.toByteArray(Charsets.UTF_8)
                if (bytes.isEmpty()) {
                    exchange.sendResponseHeaders(code, -1)
                    return
                }
                exchange.responseHeaders.add("Cache-Control", "public, max-age=3600")
                exchange.sendResponseHeaders(code, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
            is java.io.ByteArrayInputStream -> {
                val bytes = body.use { it.readBytes() }
                if (bytes.isEmpty()) {
                    exchange.sendResponseHeaders(code, -1)
                    return
                }
                exchange.responseHeaders.add("Cache-Control", "public, max-age=3600")
                exchange.sendResponseHeaders(code, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
            is java.io.InputStream -> {
                exchange.sendResponseHeaders(code, 0)
                body.use { input ->
                    exchange.responseBody.use { out -> input.copyTo(out, 64 * 1024) }
                }
            }
            else -> {
                AppLog.e(TAG, "jar proxy 未知 body 类型: " + body.javaClass.name + " do=" + params["do"])
                respondPlain(exchange, 502, "unsupported jar proxy body")
            }
        }
    }

    private fun handleScriptProxy(exchange: HttpExchange, params: Map<String, String>) {
        try {
            val provider = proxy
            if (provider == null) {
                respondPlain(exchange, 502, "proxy disabled")
                return
            }
            val cacheKey = proxyCacheKey(params)
            val cached = cacheGet(cacheKey)
            val payload = cached ?: try {
                provider(params)?.also { fresh ->
                    if (fresh.status in 200..299 && fresh.body.isNotEmpty()) cachePut(cacheKey, fresh)
                }
            } catch (th: Throwable) {
                AppLog.e(TAG, "proxy dispatch failed", th)
                null
            }
            if (payload == null) {
                AppLog.i("echo--proxy-miss: " + params.entries.joinToString("&") { it.key + "=" + it.value.take(120) })
                respondPlain(exchange, 404, "")
                return
            }
            if (payload.status >= 400) {
                val head = runCatching {
                    payload.body.decodeToString(0, minOf(payload.body.size, 400))
                        .take(200)
                        .replace('\n', ' ')
                        .replace('\r', ' ')
                }.getOrDefault("")
                AppLog.d(TAG, "proxy " + payload.status + " " + payload.body.size + "B cache=" + (cached != null) + " body=" + head)
            }
            val mime = payload.mime.ifEmpty { "application/octet-stream" }
            exchange.responseHeaders.add("Content-Type", mime)
            payload.headers?.forEach { (name, value) ->
                if (name.isNotEmpty() && value.isNotEmpty()) exchange.responseHeaders.add(name, value)
            }
            if (payload.body.isNotEmpty()) exchange.responseHeaders.add("Cache-Control", "public, max-age=3600")
            val status = payload.status.coerceIn(100, 599)
            if (payload.body.isEmpty()) {
                exchange.sendResponseHeaders(status, -1)
                return
            }
            exchange.sendResponseHeaders(status, payload.body.size.toLong())
            try {
                exchange.responseBody.use { it.write(payload.body) }
            } catch (aborted: java.io.IOException) {
                AppLog.d(TAG, "proxy client aborted")
            }
        } catch (th: Throwable) {
            AppLog.e(TAG, "proxy response failed", th)
        }
    }

    /** 桌面端 `/media`：spider.jar 用它读当前播放时长/进度（见 [DesktopMediaState]）。 */
    private fun handleMedia(exchange: HttpExchange) {
        try {
            val json = DesktopMediaState.json()
            val bytes = json.toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/json; charset=utf-8")
            exchange.responseHeaders.add("Cache-Control", "no-store")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        } catch (th: Throwable) {
            AppLog.e(TAG, "media failed", th)
        } finally {
            exchange.close()
        }
    }

    private fun proxyCacheKey(params: Map<String, String>): String {
        val sorted = params.entries.sortedBy { it.key }
        return sorted.joinToString("&") { it.key + "=" + it.value }
    }

    private fun cacheGet(key: String): ProxyPayload? {
        synchronized(proxyCacheLock) { return proxyCache[key] }
    }

    private fun cachePut(key: String, payload: ProxyPayload) {
        synchronized(proxyCacheLock) {
            proxyCache[key] = payload
        }
    }

    private fun respondPlain(exchange: HttpExchange, status: Int, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        exchange.responseHeaders.add("Content-Type", "text/plain; charset=utf-8")
        exchange.sendResponseHeaders(status, if (bytes.isEmpty()) -1 else bytes.size.toLong())
        if (bytes.isNotEmpty()) exchange.responseBody.use { it.write(bytes) }
    }

    private fun handle(exchange: HttpExchange) {
        try {
            val params = HashMap<String, String>()
            parseQuery(exchange.requestURI.rawQuery, params)
            if (exchange.requestMethod.equals("POST", ignoreCase = true)) {
                parseForm(exchange.requestBody.readBytes().toString(Charsets.UTF_8), params)
            }
            val action = params["do"]
            val key = params["key"]
            if (key.isNullOrEmpty()) {
                respond(exchange, "")
                return
            }
            val cacheKey = cacheKey(params["rule"], key)
            when (action) {
                "get" -> respond(exchange, read(cacheKey))
                "set" -> {
                    write(cacheKey, params["value"] ?: "")
                    respond(exchange, "OK")
                }
                "del" -> {
                    delete(cacheKey)
                    respond(exchange, "OK")
                }
                else -> respond(exchange, "OK")
            }
        } catch (th: Throwable) {
            try {
                respond(exchange, "OK")
            } catch (ignored: Throwable) {
                exchange.close()
            }
        } finally {
            exchange.close()
        }
    }

    private fun respond(exchange: HttpExchange, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        exchange.responseHeaders.add("Content-Type", "text/plain; charset=utf-8")
        exchange.sendResponseHeaders(200, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
    }

    private fun cacheKey(rule: String?, key: String): String {
        return "cache_" + (if (rule.isNullOrEmpty()) "" else rule + "_") + key
    }

    private fun fileOf(cacheKey: String): File {
        val digest = MessageDigest.getInstance("SHA-256").digest(cacheKey.toByteArray(Charsets.UTF_8))
        val name = digest.joinToString("") { "%02x".format(it) }
        return File(root, name)
    }

    private fun read(cacheKey: String): String {
        synchronized(lock) {
            val file = fileOf(cacheKey)
            if (!file.isFile) return ""
            return try {
                file.readText(Charsets.UTF_8)
            } catch (th: Throwable) {
                ""
            }
        }
    }

    private fun write(cacheKey: String, value: String) {
        synchronized(lock) {
            val target = fileOf(cacheKey)
            val tmp = File(target.parentFile, target.name + ".tmp")
            tmp.writeText(value, Charsets.UTF_8)
            if (!tmp.renameTo(target)) {
                target.delete()
                tmp.renameTo(target)
            }
        }
    }

    private fun delete(cacheKey: String) {
        synchronized(lock) {
            fileOf(cacheKey).delete()
        }
    }

    private fun parseQuery(rawQuery: String?, params: HashMap<String, String>) {
        if (rawQuery.isNullOrEmpty()) return
        for (pair in rawQuery.split("&")) {
            if (pair.isEmpty()) continue
            val index = pair.indexOf('=')
            if (index < 0) {
                params[decode(pair)] = ""
            } else {
                params[decode(pair.substring(0, index))] = decode(pair.substring(index + 1))
            }
        }
    }

    private fun parseForm(body: String, params: HashMap<String, String>) {
        if (body.isEmpty()) return
        for (pair in body.split("&")) {
            if (pair.isEmpty()) continue
            val index = pair.indexOf('=')
            if (index < 0) {
                params[decode(pair)] = ""
            } else {
                params[decode(pair.substring(0, index))] = decode(pair.substring(index + 1))
            }
        }
    }

    private fun decode(text: String): String {
        return try {
            URLDecoder.decode(text, "UTF-8")
        } catch (th: Throwable) {
            text
        }
    }

    companion object {
        const val DEFAULT_PORT = 9978
        private const val SERVER_THREADS = 8
        private const val PROXY_CACHE_ENTRIES = 128
        private const val TAG = "DesktopCacheServer"
    }
}
