package com.github.avbox.desktop.data

import com.github.avbox.osc.net.HttpClients
import com.github.avbox.osc.proxy.ProxyRuntime
import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.KV
import java.net.InetSocketAddress
import java.net.Proxy

/**
 * 桌面端手动上游代理（HTTP / SOCKS5）。
 *
 * 作用范围：
 *  - OkHttp 全局（配置拉取、站点请求、更新检查、WebDAV）——通过 [HttpClients.setUpstreamProxy]
 *  - mpv 播放 —— 由播放器读取 [mpvProxy] 设置 `http-proxy`
 *
 * 本机、私有网段、局域网域名始终直连（[ProxyRuntime.isBypassed]，与手机端同一套规则），
 * 避免把本地服务与 DLNA 塞进代理。
 */
object DesktopProxy {

    private const val PREFIX = "desktop_proxy_"
    private const val K_ENABLED = PREFIX + "enabled"
    private const val K_TYPE = PREFIX + "type"
    private const val K_HOST = PREFIX + "host"
    private const val K_PORT = PREFIX + "port"
    private const val K_USER = PREFIX + "user"
    private const val K_PASSWORD = PREFIX + "password"

    const val TYPE_HTTP = "http"
    const val TYPE_SOCKS5 = "socks5"

    var enabled: Boolean
        get() = KV.get(K_ENABLED, false)
        set(value) { KV.put(K_ENABLED, value) }

    /** [TYPE_HTTP] 或 [TYPE_SOCKS5]。 */
    var type: String
        get() = KV.get(K_TYPE, TYPE_HTTP).trim().ifBlank { TYPE_HTTP }
        set(value) { KV.put(K_TYPE, value.trim()) }

    var host: String
        get() = KV.get(K_HOST, "").trim()
        set(value) { KV.put(K_HOST, value.trim()) }

    var port: Int
        get() = KV.get(K_PORT, 7890)
        set(value) { KV.put(K_PORT, value) }

    var user: String
        get() = KV.get(K_USER, "").trim()
        set(value) { KV.put(K_USER, value.trim()) }

    var password: String
        get() = KV.get(K_PASSWORD, "")
        set(value) { KV.put(K_PASSWORD, value) }

    val configured: Boolean
        get() = host.isNotBlank() && port in 1..65535

    private val proxyOrNull: Proxy?
        get() {
            if (!enabled || !configured) return null
            val socket = InetSocketAddress.createUnresolved(host, port)
            val proxyType = if (type == TYPE_SOCKS5) Proxy.Type.SOCKS else Proxy.Type.HTTP
            return Proxy(proxyType, socket)
        }

    private val userInfo: String?
        get() = if (user.isNotBlank() && password.isNotEmpty()) "$user:$password" else null

    /** 应用/关闭代理；调用后现有连接池会被清空，新请求立即生效。 */
    fun applyNow() {
        val proxy = proxyOrNull
        HttpClients.setUpstreamProxy(proxy, if (proxy != null) userInfo else null)
        if (proxy == null) {
            AppLog.i("echo-desktop proxy disabled")
        } else {
            AppLog.i("echo-desktop proxy applied type=$type host=$host port=$port")
        }
    }

    /** mpv 的 `http-proxy` 值；未启用返回 null。SOCKS5 用 `socks5://` 前缀。 */
    fun mpvProxy(): String? {
        if (!enabled || !configured) return null
        val auth = userInfo?.let { "$it@" } ?: ""
        return if (type == TYPE_SOCKS5) {
            "socks5://$auth$host:$port"
        } else {
            "http://$auth$host:$port"
        }
    }

    fun describe(): String = when {
        !enabled -> "未启用（直连 / 跟随系统代理）"
        !configured -> "已启用但地址或端口未填写"
        type == TYPE_SOCKS5 -> "SOCKS5 $host:$port"
        else -> "HTTP $host:$port"
    }
}
