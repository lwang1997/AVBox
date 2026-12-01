package com.github.avbox.osc.proxy

import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 代理运行态：只保存一个本地 mixed 端口。
 * net 层的 ProxySelector 直接读这里，避免 net <-> proxy 的包级循环依赖。
 */
object ProxyRuntime {

    @Volatile
    var activePort: Int = 0
        private set

    private val listeners = CopyOnWriteArrayList<(Int) -> Unit>()

    val isRouting: Boolean
        get() = activePort > 0

    fun addListener(listener: (Int) -> Unit) {
        if (!listeners.contains(listener)) listeners.add(listener)
        listener(activePort)
    }

    fun activate(port: Int) {
        activePort = if (port > 0) port else 0
        notifyListeners()
    }

    fun clear() {
        activePort = 0
        notifyListeners()
    }

    private fun notifyListeners() {
        val port = activePort
        for (listener in listeners) {
            try {
                listener(port)
            } catch (_: Throwable) {
                // listener 自己处理
            }
        }
    }

    fun proxyForHost(host: String?): Proxy? {
        if (activePort <= 0) return null
        if (isBypassed(host)) return null
        return Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved("127.0.0.1", activePort))
    }

    /**
     * WebView 的 PROXY_OVERRIDE 用 Chromium 的 bypass 语法，和 isBypassed 是同一套语义的两种写法。
     * 改这里时同步改 isBypassed，否则内网页面（投屏、DLNA 控制台）会被塞进代理。
     */
    val webViewBypassRules: List<String> = listOf(
        "localhost",
        "127.0.0.0/8",
        "::1",
        "10.0.0.0/8",
        "172.16.0.0/12",
        "192.168.0.0/16",
        "169.254.0.0/16",
        "*.local",
        "*.lan",
        "*.home.arpa",
    )

    /** 本机、私有网段、局域网域名永远直连：本地服务、DLNA、投屏都靠它。 */
    fun isBypassed(host: String?): Boolean {
        if (host.isNullOrBlank()) return true
        val value = host.trim().trim('[', ']').lowercase()
        if (value.isEmpty()) return true
        if (value == "localhost" || value.startsWith("127.") || value == "::1" || value == "0.0.0.0") return true
        if (value.endsWith(".local") || value.endsWith(".lan") || value.endsWith(".home.arpa")) return true
        if (value.contains(':')) {
            return value == "::1" ||
                value.startsWith("fe80:") ||
                value.startsWith("fc") ||
                value.startsWith("fd")
        }
        if (!isIpv4(value)) return false
        if (value.startsWith("10.")) return true
        if (value.startsWith("192.168.")) return true
        if (value.startsWith("169.254.")) return true
        if (value.startsWith("172.")) {
            val second = value.split('.').getOrNull(1)?.toIntOrNull() ?: return false
            if (second in 16..31) return true
        }
        return false
    }

    private fun isIpv4(value: String): Boolean {
        val parts = value.split('.')
        if (parts.size != 4) return false
        return parts.all { part ->
            val number = part.toIntOrNull() ?: return@all false
            number in 0..255
        }
    }
}
