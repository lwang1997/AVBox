package com.github.avbox.desktop.data

import com.github.avbox.desktop.DesktopCacheServer
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.URL
import java.nio.file.Files
import java.util.Collections
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 网盘直链分段代理：mpv 发开放式 Range 时，上游必须只收到有界 Range（夸克对开放
 * Range 限速 ~100KB/s，有界能到 ~2.5MB/s），且字节流、拖动、HEAD 都要对。
 */
class DesktopPanStreamTest {

    private lateinit var upstream: HttpServer
    private lateinit var server: DesktopCacheServer
    private lateinit var payload: ByteArray
    private val ranges: MutableList<String> = Collections.synchronizedList(mutableListOf())

    /** 上游是否忽略 Range（模拟不支持分段的镜像站）。 */
    private var ignoreRange = false

    private var dir: File? = null

    @BeforeTest
    fun setUp() {
        payload = Random(7).nextBytes(20 * 1024 * 1024)
        upstream = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        upstream.createContext("/file.mkv") { exchange -> serveUpstream(exchange) }
        upstream.executor = java.util.concurrent.Executors.newFixedThreadPool(8)
        upstream.start()
        dir = Files.createTempDirectory("pan-stream").toFile()
        server = DesktopCacheServer(dir!!, preferredPort = 0, fileRoot = File(dir, "file"))
        server.start()
        DesktopPanStream.attach(server)
    }

    @AfterTest
    fun tearDown() {
        server.close()
        upstream.stop(0)
        dir?.deleteRecursively()
    }

    private fun serveUpstream(exchange: HttpExchange) {
        try {
            val range = exchange.requestHeaders.getFirst("Range").orEmpty()
            synchronized(ranges) { ranges.add(range) }
            val total = payload.size.toLong()
            exchange.responseHeaders.add("Content-Type", "video/x-matroska")
            if (ignoreRange || range.isEmpty()) {
                exchange.sendResponseHeaders(200, total)
                exchange.responseBody.use { it.write(payload) }
                return
            }
            val spec = range.removePrefix("bytes=").substringBefore(',')
            val dash = spec.indexOf('-')
            val start = spec.substring(0, dash).toLong()
            val end = spec.substring(dash + 1).toLongOrNull()?.coerceAtMost(total - 1) ?: (total - 1)
            val count = (end - start + 1).toInt()
            exchange.responseHeaders.add("Content-Range", "bytes $start-$end/$total")
            exchange.sendResponseHeaders(206, count.toLong())
            exchange.responseBody.use { it.write(payload, start.toInt(), count) }
        } finally {
            exchange.close()
        }
    }

    private fun upstreamUrl(): String = "http://127.0.0.1:" + upstream.address.port + "/file.mkv"

    private fun localUrl(threads: Int = 4, headers: Map<String, String> = mapOf("Cookie" to "k=v")): String {
        val local = DesktopPanStream.wrap(upstreamUrl(), headers, threads, "test")
        return requireNotNull(local) { "wrap 应该返回本地地址" }
    }

    private fun get(url: String, range: String? = null, method: String = "GET"): Pair<Int, ByteArray> {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.requestMethod = method
        if (range != null) connection.setRequestProperty("Range", range)
        connection.connectTimeout = 5_000
        connection.readTimeout = 60_000
        val code = connection.responseCode
        val body = if (method == "HEAD") ByteArray(0) else connection.inputStream.use { it.readBytes() }
        connection.disconnect()
        return code to body
    }

    @Test
    fun servesWholeFileWithBoundedUpstreamRanges() {
        val url = localUrl(threads = 4)
        val (code, body) = get(url)
        assertEquals(200, code)
        assertEquals(payload.size, body.size)
        assertTrue(body.contentEquals(payload), "字节流必须与上游一致")

        val seen = synchronized(ranges) { ranges.toList() }
        assertTrue(seen.isNotEmpty(), "上游必须被请求")
        assertTrue(
            seen.none { it.endsWith("-") },
            "上游不能收到开放式 Range（那会被 CDN 限速），实际收到: " + seen,
        )
        assertTrue(seen.size >= 3, "20MB 至少切成 3 段（每段 8MB），实际: " + seen.size)
    }

    @Test
    fun honoursClientRangeForSeeking() {
        val url = localUrl(threads = 2)
        val (code, body) = get(url, "bytes=5000000-5000999")
        assertEquals(206, code)
        assertEquals(1000, body.size)
        assertTrue(body.contentEquals(payload.copyOfRange(5_000_000, 5_001_000)))
    }

    @Test
    fun headDoesNotStreamBody() {
        val url = localUrl()
        val (code, body) = get(url, "bytes=0-", method = "HEAD")
        assertEquals(206, code)
        assertEquals(0, body.size)
    }

    @Test
    fun deliverableSurvivesGigabyteRange() {
        // 6.7GB 的剩余长度直接 toInt 会溢出成负数 → read 提前返回 -1 → 206 但 0 字节
        assertEquals(128 * 1024, DesktopPanStream.deliverable(128 * 1024, 4 * 1024 * 1024, 7_162_526_522L))
        assertEquals(1000, DesktopPanStream.deliverable(128 * 1024, 4 * 1024 * 1024, 1000L))
        assertEquals(0, DesktopPanStream.deliverable(128 * 1024, 0, 7_162_526_522L))
    }

    @Test
    fun fallsBackWhenUpstreamIgnoresRange() {
        ignoreRange = true
        val url = localUrl()
        val (code, body) = get(url)
        assertEquals(200, code)
        assertTrue(body.contentEquals(payload), "不支持分段时要原样转发整段")
    }
}
