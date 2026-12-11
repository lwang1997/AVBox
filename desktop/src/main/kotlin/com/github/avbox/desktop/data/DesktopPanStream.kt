package com.github.avbox.desktop.data

import com.github.avbox.osc.util.AppLog
import com.sun.net.httpserver.HttpExchange
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.ArrayDeque
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * 网盘直链的本地分段代理（等价手机端 jar 的「GO 多线程代理」，但纯 JVM 实现）。
 *
 * 为什么需要它：夸克 CDN 对**开放式** Range（`Range: bytes=0-`）限速约 100 KB/s，
 * 而**有界** Range（`Range: bytes=a-b`）单连接能到 ~2.5 MB/s。mpv/libavformat 播放
 * 网络文件时发的正是开放式 Range，于是 6.7 GB 的片子只有 0.8 Mbps，怎么都卡。
 * 这里给 mpv 一个本地 HTTP 地址，向上游改发有界分段请求，顺带按 jar 给的线程数并发，
 * 把吞吐拉回正常水平（实测同一条夸克直链 100 KB/s → 2.6 MB/s）。
 *
 * 用法：解析出直链后 [wrap] 拿到 `http://127.0.0.1:9978/panstream/<token>`，交给 mpv；
 * 上游 header（Cookie/Referer/UA）只在这里加，不下发给 mpv。
 */
object DesktopPanStream {

    /**
     * 单个上游分段请求的大小。夸克是「每请求先快后限速」：同一时刻实测 4MB 一段比
     * 8MB 一段的字节均速更高（2.4 MB/s vs 1.5 MB/s），而且段小一点拖动响应也更快。
     */
    private const val CHUNK_BYTES = 4L * 1024 * 1024

    /** jar 没给线程数时的默认并发（实测 3 路最快，8 路反而被 CDN 降速到 1MB/s）。 */
    private const val DEFAULT_THREADS = 3

    /** 同时保留的播放目标数（换集/换源会累积，超出丢最旧的）。 */
    private const val MAX_TARGETS = 8

    /** 每个分段读取的兜底超时：CDN 假死时别把 HTTP 线程永远占住。 */
    private const val CHUNK_TIMEOUT_SECONDS = 60L

    private val client: HttpClient by lazy {
        HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(15))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .version(HttpClient.Version.HTTP_1_1)
            .build()
    }

    private val targets = ConcurrentHashMap<String, Target>()

    @Volatile
    private var baseUrl: String? = null

    /** 挂在 [com.github.avbox.desktop.DesktopCacheServer] 的 `/panstream` 路由上。 */
    fun attach(server: com.github.avbox.desktop.DesktopCacheServer) {
        server.panStream = { exchange, token -> handle(exchange, token) }
        baseUrl = server.baseUrl() + "/panstream"
    }

    /**
     * 把一个网盘直链登记成本地代理地址。
     *
     * @param direct 上游直链（jar 解析出来的 `download_url`）
     * @param headers 请求上游要带的 header（Cookie / Referer / User-Agent 等）
     * @param threads jar 给的建议线程数（`merge.F.a.c` 返回的第二项），≤1 时按 1 路
     * @return 本地地址；服务未启动或地址不适合代理时返回 null（调用方回落到直链）
     */
    fun wrap(direct: String, headers: Map<String, String>, threads: Int, label: String): String? {
        val base = baseUrl ?: return null
        val url = direct
        if (!url.startsWith("http", ignoreCase = true)) return null
        // m3u8 的每个分片都很小，套一层本地代理只会更慢
        if (url.contains(".m3u8", ignoreCase = true)) return null
        val token = UUID.randomUUID().toString().replace("-", "").take(20)
        targets[token] = Target(
            url = url,
            headers = headers,
            threads = if (threads <= 0) DEFAULT_THREADS else threads.coerceIn(1, 4),
            label = label,
            createdAt = System.currentTimeMillis(),
        )
        trim()
        return "$base/$token"
    }

    private fun trim() {
        if (targets.size <= MAX_TARGETS) return
        targets.entries
            .sortedBy { it.value.createdAt }
            .take(targets.size - MAX_TARGETS)
            .forEach { targets.remove(it.key) }
    }

    /* ------------------------------------------------------------ HTTP 处理 */

    private fun handle(exchange: HttpExchange, token: String) {
        val target = targets[token]
        if (target == null) {
            answer(exchange, 404, "unknown stream")
            return
        }
        try {
            val probe = probe(target)
            if (!probe.rangeOk) {
                // 不支持分段：只能整段转发，至少保证能播（速度听上游的）
                AppLog.i("echo-desktop panstream no-range-support " + target.label)
                relayWhole(exchange, target, probe)
                return
            }
            serveRange(exchange, target, probe)
        } catch (th: Throwable) {
            if (!isClientAbort(th)) AppLog.e("echo-desktop panstream failed " + target.label + ": " + th.message)
        } finally {
            exchange.close()
        }
    }

    private fun serveRange(exchange: HttpExchange, target: Target, probe: Probe) {
        val total = probe.total
        val head = exchange.requestMethod.equals("HEAD", ignoreCase = true)
        val rangeHeader = exchange.requestHeaders.getFirst("Range")
        val range = parseRange(rangeHeader, total)
        val start = range?.first ?: 0L
        val end = range?.second ?: (total - 1)
        val length = end - start + 1
        exchange.responseHeaders.add("Content-Type", probe.contentType)
        exchange.responseHeaders.add("Accept-Ranges", "bytes")
        exchange.responseHeaders.add("Cache-Control", "no-store")
        if (range != null) {
            exchange.responseHeaders.add("Content-Range", "bytes $start-$end/$total")
        }
        exchange.sendResponseHeaders(if (range != null) 206 else 200, if (head) -1L else length)
        if (head) return

        val beganAt = System.nanoTime()
        var served = 0L
        PanRangeStream(target, start, end, probe).use { input ->
            exchange.responseBody.use { output ->
                val buffer = ByteArray(128 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    output.write(buffer, 0, read)
                    served += read
                }
                output.flush()
            }
        }
        val millis = (System.nanoTime() - beganAt) / 1_000_000
        val mbps = if (millis > 0) served / 1024.0 / 1024.0 / (millis / 1000.0) else 0.0
        AppLog.i(
            "echo-desktop panstream done " + target.label +
                " range=" + start + "-" + end + "/" + total +
                " threads=" + target.threads +
                " served=" + served + "B ms=" + millis +
                " MBps=" + String.format("%.2f", mbps),
        )
    }

    /** 上游完全不支持 Range 时的兜底：发一次普通 GET，把 body 原样倒给播放器。 */
    private fun relayWhole(exchange: HttpExchange, target: Target, probe: Probe) {
        val head = exchange.requestMethod.equals("HEAD", ignoreCase = true)
        val request = requestBuilder(target, "bytes=0-").build()
        val response = client.send(request, HttpResponse.BodyHandlers.ofInputStream())
        if (response.statusCode() !in 200..299) {
            answer(exchange, 502, "upstream " + response.statusCode())
            response.body().close()
            return
        }
        val type = response.headers().firstValue("content-type").orElse(probe.contentType)
        val declared = response.headers().firstValue("content-length").orElse("").toLongOrNull()
        exchange.responseHeaders.add("Content-Type", type.ifEmpty { "application/octet-stream" })
        exchange.responseHeaders.add("Accept-Ranges", "none")
        val head0 = head
        if (head0) {
            exchange.sendResponseHeaders(200, -1)
            response.body().close()
            return
        }
        exchange.sendResponseHeaders(200, declared ?: 0)
        response.body().use { input ->
            exchange.responseBody.use { output -> input.copyTo(output, 128 * 1024) }
        }
    }

    /* ------------------------------------------------------------- 上游探测 */

    private class Probe(val total: Long, val contentType: String, val rangeOk: Boolean)

    /** 用 `bytes=0-0` 探一次：既拿总长度（`Content-Range` 的 `/total`），也验证是否真支持 Range。 */
    private fun probe(target: Target): Probe {
        target.probe?.let { return it }
        val response = client.send(
            requestBuilder(target, "bytes=0-0").build(),
            HttpResponse.BodyHandlers.ofInputStream(),
        )
        response.body().close()
        val contentRange = response.headers().firstValue("content-range").orElse("")
        val total = contentRange.substringAfter('/', "").trim().toLongOrNull()
        val type = response.headers().firstValue("content-type").orElse("").ifEmpty { "application/octet-stream" }
        val result = Probe(
            total = total ?: -1L,
            contentType = type,
            rangeOk = response.statusCode() == 206 && total != null && total > 0,
        )
        target.probe = result
        AppLog.i(
            "echo-desktop panstream probe " + target.label +
                " code=" + response.statusCode() + " total=" + result.total +
                " type=" + type + " rangeOk=" + result.rangeOk,
        )
        return result
    }

    private fun requestBuilder(target: Target, range: String): HttpRequest.Builder {
        val builder = HttpRequest.newBuilder(URI.create(target.url))
            .GET()
            .timeout(Duration.ofSeconds(30))
            .header("Range", range)
        target.headers.forEach { (name, value) ->
            val key = name.trim()
            if (key.isEmpty() || value.isBlank()) return@forEach
            if (key.equals("Range", true)) return@forEach
            if (key.equals("Host", true)) return@forEach
            if (key.equals("Connection", true)) return@forEach
            if (key.equals("Content-Length", true)) return@forEach
            if (key.equals("Accept-Encoding", true)) return@forEach
            runCatching { builder.header(key, value) }
        }
        return builder
    }

    /* ------------------------------------------------------------ 分段读取 */

    /**
     * 按 [CHUNK_BYTES] 顺序读取 [start]..[end]：
     * 上游只收到有界 Range，多个分段（[Target.threads] 路）并发下载、按顺序投递，
     * 内存里最多压着 `threads + 1` 个分段。
     */
    private class PanRangeStream(
        private val target: Target,
        start: Long,
        private val end: Long,
        private val probe: Probe,
    ) : InputStream() {

        private val workers: Int = target.threads.coerceIn(1, 4)
        private val pool: ExecutorService = Executors.newFixedThreadPool(workers) { runnable ->
            Thread(runnable, "desktop-pan-stream").apply { isDaemon = true }
        }
        private val pending = ArrayDeque<Future<ByteArray>>()
        private var nextFrom = start
        private var position = start
        private var buffer: ByteArray = EMPTY
        private var bufferPos = 0
        private var closed = false

        override fun read(): Int {
            val single = ByteArray(1)
            val read = read(single, 0, 1)
            return if (read <= 0) -1 else single[0].toInt() and 0xff
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (closed || position > end) return -1
            if (bufferPos >= buffer.size && !fill()) return -1
            // 注意 remainingInRange 可能是 7GB 级别，不能先 toInt 再 min（会溢出成负数）
            val count = deliverable(len, buffer.size - bufferPos, end - position + 1)
            if (count <= 0) return -1
            System.arraycopy(buffer, bufferPos, b, off, count)
            bufferPos += count
            position += count
            return count
        }

        /** 队列空了就取一个已下好的分段；取不到说明读完了。 */
        private fun fill(): Boolean {
            while (bufferPos >= buffer.size) {
                prime()
                val future = if (pending.isEmpty()) null else pending.removeFirst()
                if (future == null) return false
                buffer = await(future)
                bufferPos = 0
                if (buffer.isEmpty()) return false
            }
            return true
        }

        private fun prime() {
            while (pending.size < workers && nextFrom <= end) {
                val from = nextFrom
                val to = minOf(from + CHUNK_BYTES - 1, end)
                nextFrom = to + 1
                pending.addLast(pool.submit<ByteArray> { fetch(from, to) })
            }
        }

        private fun await(future: Future<ByteArray>): ByteArray {
            return try {
                future.get(CHUNK_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            } catch (th: TimeoutException) {
                future.cancel(true)
                throw IOException("分段下载超时", th)
            } catch (th: InterruptedException) {
                Thread.currentThread().interrupt()
                throw IOException("分段下载被中断", th)
            } catch (th: java.util.concurrent.ExecutionException) {
                val cause = th.cause ?: th
                throw IOException("分段下载失败: " + (cause.message ?: cause.javaClass.simpleName), cause)
            }
        }

        private fun fetch(from: Long, to: Long): ByteArray {
            val response = client.send(
                requestBuilder(target, "bytes=" + from + "-" + to).build(),
                HttpResponse.BodyHandlers.ofInputStream(),
            )
            response.body().use { input ->
                if (response.statusCode() !in 200..299) {
                    throw IOException("上游 " + response.statusCode())
                }
                // 理论上都是 206；万一上游忽略 Range 回 200，只读到本分段长度为止，不会吃满内存
                return readExactly(input, (to - from + 1).toInt())
            }
        }

        private fun readExactly(input: InputStream, size: Int): ByteArray {
            val data = ByteArray(size)
            var offset = 0
            while (offset < size) {
                val read = input.read(data, offset, size - offset)
                if (read < 0) break
                offset += read
            }
            if (offset == size) return data
            if (offset == 0) throw IOException("上游返回空数据")
            return data.copyOf(offset)
        }

        override fun close() {
            if (closed) return
            closed = true
            while (pending.isNotEmpty()) pending.removeFirst().cancel(true)
            pool.shutdownNow()
        }

        companion object {
            private val EMPTY = ByteArray(0)
        }
    }

    private class Target(
        val url: String,
        val headers: Map<String, String>,
        val threads: Int,
        val label: String,
        val createdAt: Long,
    ) {
        @Volatile
        var probe: Probe? = null
    }

    /* -------------------------------------------------------------- 小工具 */

    /**
     * 单次 read 能交付多少字节。
     *
     * 剩余长度是文件级（GB 量级），必须先转 Long 再取最小值——直接用 `toInt()`
     * 会把 7GB 溢出成负数，`read` 于是返回 -1、播放器拿到一个 0 字节的 206。
     */
    internal fun deliverable(len: Int, buffered: Int, remaining: Long): Int =
        minOf(len.toLong(), buffered.toLong(), remaining).coerceAtLeast(0).toInt()

    /** `bytes=a-b` / `bytes=a-` / `bytes=-n`；解析不了返回 null（按整段处理）。 */
    private fun parseRange(header: String?, total: Long): Pair<Long, Long>? {
        if (header.isNullOrBlank() || total <= 0) return null
        if (!header.startsWith("bytes=", ignoreCase = true)) return null
        val spec = header.substring(6).substringBefore(',').trim()
        val dash = spec.indexOf('-')
        if (dash < 0) return null
        val startText = spec.substring(0, dash).trim()
        val endText = spec.substring(dash + 1).trim()
        if (startText.isEmpty()) {
            val tail = endText.toLongOrNull() ?: return null
            if (tail <= 0) return null
            return (total - tail).coerceAtLeast(0) to (total - 1)
        }
        val start = startText.toLongOrNull() ?: return null
        if (start >= total) return total - 1 to total - 1
        val end = endText.toLongOrNull()?.coerceAtMost(total - 1) ?: (total - 1)
        if (end < start) return null
        return start to end
    }

    private fun answer(exchange: HttpExchange, status: Int, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        exchange.responseHeaders.add("Content-Type", "text/plain; charset=utf-8")
        exchange.sendResponseHeaders(status, if (bytes.isEmpty()) -1 else bytes.size.toLong())
        if (bytes.isNotEmpty()) runCatching { exchange.responseBody.use { it.write(bytes) } }
    }

    /** 播放器拖动/关闭都会直接断连接，这类 IOException 不值得打 error 日志。 */
    private fun isClientAbort(th: Throwable): Boolean {
        var cursor: Throwable? = th
        while (cursor != null) {
            val message = cursor.message.orEmpty().lowercase()
            if (message.contains("broken pipe")) return true
            if (message.contains("connection reset")) return true
            if (message.contains("stream closed")) return true
            if (message.contains("aborted")) return true
            // Windows 中文版：An established connection was aborted by the software in your host machine
            if (message.contains("中止")) return true
            if (message.contains("强迫关闭")) return true
            cursor = cursor.cause
        }
        return false
    }
}
