package com.github.avbox.osc.net

import com.github.avbox.osc.bean.ProxyRule
import com.github.avbox.osc.proxy.ProxyRuntime

import java.io.IOException
import java.net.InetSocketAddress
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.util.ArrayList
import java.util.Collections
import java.util.concurrent.CopyOnWriteArrayList

class OkProxySelector : ProxySelector() {

    val proxy: MutableList<ProxyRule> = CopyOnWriteArrayList()
    private val system: ProxySelector? = ProxySelector.getDefault()

    /** 桌面端手动配置的上游代理（HTTP / SOCKS5）：规则未命中时统一走它。 */
    @Volatile
    private var upstreamProxy: java.net.Proxy? = null

    @Volatile
    private var upstreamHost: String? = null

    @Volatile
    private var upstreamUserInfo: String? = null

    @Synchronized
    fun setUpstream(proxy: java.net.Proxy?, userInfo: String?) {
        upstreamProxy = proxy
        upstreamHost = (proxy?.address() as? InetSocketAddress)?.hostString
        upstreamUserInfo = userInfo
    }

    /** 代理认证用：只有当前连接的代理就是配置的上游代理时才回传账号密码。 */
    fun upstreamUserInfoFor(proxyHost: String?): String? {
        val host = upstreamHost ?: return null
        if (proxyHost == null || !host.equals(proxyHost, ignoreCase = true)) return null
        return upstreamUserInfo
    }

    @Synchronized
    fun addAll(items: List<ProxyRule>?) {
        if (items == null || items.isEmpty()) return
        for (item in items) {
            if (item != null) item.init()
        }
        proxy.addAll(items)
        Collections.sort(proxy)
    }

    @Synchronized
    fun clear() {
        proxy.clear()
    }

    private fun fallback(uri: URI?): List<java.net.Proxy> {
        // 手动代理优先于系统代理；私有网段已在 select() 里提前直连
        upstreamProxy?.let { return listOf(it) }
        if (system != null && uri != null) return system.select(uri)
        val result: MutableList<java.net.Proxy> = ArrayList()
        result.add(java.net.Proxy.NO_PROXY)
        return result
    }

    override fun select(uri: URI?): List<java.net.Proxy> {
        if (uri == null || uri.host == null) return fallback(uri)
        val host = uri.host
        if (ProxyRuntime.isBypassed(host)) {
            return listOf(java.net.Proxy.NO_PROXY)
        }
        for (item in proxy) {
            for (rule in item.getHosts()) {
                if (rule == null) continue
                if (containOrMatch(host, rule)) {
                    val proxies = item.getProxies()
                    return if (proxies.isEmpty()) fallback(uri) else proxies
                }
            }
        }
        val local = ProxyRuntime.proxyForHost(host)
        if (local != null) return listOf(local)
        return fallback(uri)
    }

    override fun connectFailed(uri: URI, socketAddress: SocketAddress, e: IOException) {
        if (system != null) system.connectFailed(uri, socketAddress, e)
    }

    private fun containOrMatch(text: String, rule: String): Boolean {
        return try {
            text.contains(rule) || text.matches(Regex(rule))
        } catch (th: Throwable) {
            false
        }
    }
}
