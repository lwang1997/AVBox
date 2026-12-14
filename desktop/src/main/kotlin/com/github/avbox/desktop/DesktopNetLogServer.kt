package com.github.avbox.desktop

import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.net.NetLog
import com.github.avbox.osc.util.net.NetLogPage
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer

import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.URLDecoder
import java.util.concurrent.Executors

/**
 * 局域网网络调试面板（默认 `0.0.0.0:9979`）。
 *
 * 与 [DesktopCacheServer] 分开起，是因为 9978 只绑回环地址：源脚本的 `/cache`、`/file`、
 * `/proxy` 不应该因为要看日志而暴露到局域网。这里只对外提供只读的日志页与 JSON 快照，
 * 且必须由用户显式开启（见源工具页的「局域网日志」）。
 */
object DesktopNetLogServer {

    const val DEFAULT_PORT = 9979

    private const val TAG = "DesktopNetLogServer"

    private const val MAX_LIMIT = 600

    @Volatile
    private var server: HttpServer? = null

    @Volatile
    var port: Int = 0
        private set

    fun running(): Boolean = server != null

    /** 启动面板；已经在跑就直接返回当前地址。绑定失败时退回随机端口。 */
    fun start(preferredPort: Int = DEFAULT_PORT): String? {
        server?.let { return url() }
        synchronized(this) {
            server?.let { return url() }
            val instance = try {
                HttpServer.create(InetSocketAddress("0.0.0.0", preferredPort), 0)
            } catch (th: Throwable) {
                AppLog.w(TAG, "bind 0.0.0.0:" + preferredPort + " failed (" + th.message + "), fallback to ephemeral port")
                try {
                    HttpServer.create(InetSocketAddress("0.0.0.0", 0), 0)
                } catch (inner: Throwable) {
                    AppLog.e(TAG, inner)
                    return null
                }
            }
            instance.createContext("/netlog") { exchange -> handle(exchange) }
            instance.createContext("/") { exchange -> handle(exchange) }
            instance.executor = Executors.newFixedThreadPool(2) { runnable ->
                Thread(runnable, "desktop-netlog").apply { isDaemon = true }
            }
            instance.start()
            server = instance
            port = instance.address.port
            AppLog.i(TAG + ": 网络日志面板已开启 " + url())
            return url()
        }
    }

    fun stop() {
        synchronized(this) {
            val current = server ?: return
            server = null
            port = 0
            try {
                current.stop(0)
            } catch (ignored: Throwable) {
            }
        }
    }

    /** 浏览器可访问的地址；未开启时为 null。 */
    fun url(): String? {
        if (server == null) return null
        return "http://" + (lanIp() ?: "127.0.0.1") + ":" + port + "/netlog"
    }

    private fun handle(exchange: HttpExchange) {
        try {
            val path = exchange.requestURI.path.orEmpty().trimEnd('/')
            // 「日志记录」总开关关闭时整块路由不可用（与手机端一致）
            if (!AppLog.isLogEnabled()) {
                respond(exchange, 404, "text/plain; charset=utf-8", "404")
                return
            }
            when {
                path.isEmpty() || path == "/netlog" || path == "/netlog/index.html" ->
                    respond(exchange, 200, "text/html; charset=utf-8", NetLogPage.html())

                path == "/netlog/json" -> {
                    val since = param(exchange, "since")?.toLongOrNull() ?: 0L
                    val limit = (param(exchange, "limit")?.toIntOrNull() ?: 400).coerceIn(1, MAX_LIMIT)
                    respond(exchange, 200, "application/json; charset=utf-8", NetLog.json(since, limit))
                }

                path == "/netlog/clear" -> {
                    NetLog.clear()
                    respond(exchange, 200, "application/json; charset=utf-8", "{\"ok\":true}")
                }

                path == "/netlog/enable" || path == "/netlog/disable" -> {
                    NetLog.enabled = path == "/netlog/enable"
                    respond(
                        exchange,
                        200,
                        "application/json; charset=utf-8",
                        "{\"ok\":true,\"enabled\":" + NetLog.enabled + "}",
                    )
                }

                else -> respond(
                    exchange,
                    404,
                    "text/plain; charset=utf-8",
                    "not found: " + path + "\n网络日志面板请访问 /netlog",
                )
            }
        } catch (th: Throwable) {
            AppLog.e(TAG, th)
        } finally {
            exchange.close()
        }
    }

    private fun respond(exchange: HttpExchange, code: Int, mime: String, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        exchange.responseHeaders.add("Content-Type", mime)
        exchange.responseHeaders.add("Cache-Control", "no-store")
        exchange.sendResponseHeaders(code, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
    }

    private fun param(exchange: HttpExchange, name: String): String? {
        val query = exchange.requestURI.rawQuery ?: return null
        for (pair in query.split('&')) {
            val index = pair.indexOf('=')
            val key = if (index >= 0) pair.substring(0, index) else pair
            if (key != name) continue
            val value = if (index >= 0) pair.substring(index + 1) else ""
            return try {
                URLDecoder.decode(value, "UTF-8")
            } catch (ignored: Throwable) {
                value
            }
        }
        return null
    }

    /**
     * 挑一个局域网可用的 IPv4：优先物理网卡（无线 > 有线），跳过虚拟网卡
     * （VMware / VirtualBox / Hyper-V / ZeroTier / Docker 的 192.168.x.1 会让别人连不上）。
     *
     * Windows 上 JDK 的 `NetworkInterface.name` 只有 `ethernet_32774` 这种编号，
     * 认网卡得看 `displayName`（"VMware Virtual Ethernet Adapter…"），两个拼起来一起判。
     */
    private fun lanIp(): String? {
        var best: String? = null
        var bestScore = 0
        var anySiteLocal: String? = null
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces.hasMoreElements()) {
                val nif = interfaces.nextElement() ?: continue
                if (!nif.isUp || nif.isLoopback) continue
                val display = try {
                    nif.displayName.orEmpty()
                } catch (ignored: Throwable) {
                    ""
                }
                val label = (nif.name.orEmpty() + " " + display).lowercase()
                val virtual = VIRTUAL_HINTS.any { label.contains(it) }
                val score = when {
                    WIRELESS_HINTS.any { label.contains(it) } -> 3
                    WIRED_HINTS.any { label.contains(it) } -> 2
                    else -> 1
                }
                val addresses = nif.inetAddresses
                while (addresses.hasMoreElements()) {
                    val address = addresses.nextElement()
                    if (address !is Inet4Address || address.isLoopbackAddress || !address.isSiteLocalAddress) continue
                    val host = address.hostAddress ?: continue
                    if (virtual) {
                        if (anySiteLocal == null) anySiteLocal = host
                        continue
                    }
                    if (score > bestScore) {
                        best = host
                        bestScore = score
                    }
                }
            }
        } catch (th: Throwable) {
            AppLog.w(TAG, "读取网卡地址失败: " + th.message)
        }
        return best ?: anySiteLocal
    }

    private val WIRELESS_HINTS = listOf("wireless", "wlan", "wi-fi", "wifi", "无线")

    private val WIRED_HINTS = listOf("ethernet", "以太", "eth")

    private val VIRTUAL_HINTS = listOf(
        "vmware", "vmnet", "virtualbox", "vbox", "hyper-v", "vethernet",
        "docker", "zerotier", "tailscale", "tap", "tun", "loopback", "bluetooth", "蓝牙", "虚拟",
    )
}
