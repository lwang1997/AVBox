package com.github.avbox.desktop.data

import com.github.avbox.osc.util.AppLog
import com.github.avbox.osc.util.KV
import com.github.avbox.osc.util.net.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.constructor.SafeConstructor
import java.util.Base64

/**
 * 代理订阅（Clash / Mihomo YAML）。
 *
 * 桌面端不内置代理内核，只从订阅里挑出**单个** HTTP / SOCKS5 节点，交给现有上游代理链路
 * （OkHttp + mpv http-proxy）使用；SS / VMess / Trojan 等需要内核协议的节点会被跳过。
 */
object DesktopProxySubscription {

    private const val PREFIX = "desktop_proxy_sub_"
    private const val K_URL = PREFIX + "url"
    private const val K_YAML = PREFIX + "yaml"
    private const val K_SELECTED = PREFIX + "selected"
    private const val K_UPDATED_AT = PREFIX + "updated_at"

    private const val SUB_UA = "clash-verge/v1.7.7"

    data class Node(
        val name: String,
        val type: String,
        val server: String,
        val port: Int,
        val user: String = "",
        val password: String = "",
    ) {
        val label: String
            get() = "$name（${type.uppercase()} $server:$port）"
    }

    var url: String
        get() = KV.get(K_URL, "")
        set(value) { KV.put(K_URL, value.trim()) }

    var selectedName: String
        get() = KV.get(K_SELECTED, "")
        set(value) { KV.put(K_SELECTED, value) }

    var updatedAt: Long
        get() = KV.get(K_UPDATED_AT, 0L)
        private set(value) { KV.put(K_UPDATED_AT, value) }

    /** 下载订阅并缓存原文，返回解析出的可用节点。 */
    suspend fun updateSubscription(link: String = url): Result<List<Node>> = withContext(Dispatchers.IO) {
        val target = link.trim()
        if (target.isBlank()) return@withContext Result.failure(IllegalArgumentException("请先填写订阅地址"))
        runCatching {
            val text = if (target.startsWith("http", ignoreCase = true)) {
                Http.get(target) {
                    headers(
                        mapOf(
                            "User-Agent" to SUB_UA,
                            "Accept" to "*/*",
                        ),
                    )
                }
            } else {
                java.io.File(target).readText()
            }
            applyYaml(text)
        }.onFailure {
            AppLog.e("echo-desktop proxy subscription failed: " + it.message)
        }
    }

    /** 从本地文件导入 Clash / Mihomo 配置。 */
    fun importFile(file: java.io.File): Result<List<Node>> = runCatching {
        applyYaml(file.readText())
    }.onFailure {
        AppLog.e("echo-desktop proxy import failed: " + it.message)
    }

    private fun applyYaml(raw: String): List<Node> {
        val text = normalize(raw)
        val nodes = parse(text)
        KV.put(K_YAML, text)
        updatedAt = System.currentTimeMillis()
        AppLog.i("echo-desktop proxy subscription nodes=" + nodes.size)
        return nodes
    }

    /** 读取已缓存的订阅原文并解析（进入页面时不用重新请求）。 */
    fun cachedNodes(): List<Node> = runCatching { parse(KV.get(K_YAML, "")) }.getOrDefault(emptyList())

    /** 把节点写入手动代理配置并立即生效。 */
    fun applyNode(node: Node) {
        DesktopProxy.type = node.type
        DesktopProxy.host = node.server
        DesktopProxy.port = node.port
        DesktopProxy.user = node.user
        DesktopProxy.password = node.password
        DesktopProxy.enabled = true
        DesktopProxy.applyNow()
        selectedName = node.name
    }

    private fun normalize(raw: String): String {
        val text = raw.trim()
        if (text.contains("proxies:", ignoreCase = true)) return text
        // 部分机场返回 base64 编码的 YAML
        return runCatching {
            val decoded = String(Base64.getDecoder().decode(text), Charsets.UTF_8)
            if (decoded.contains("proxies:", ignoreCase = true)) decoded else text
        }.getOrDefault(text)
    }

    private fun parse(text: String): List<Node> {
        if (text.isBlank()) return emptyList()
        val root = runCatching {
            Yaml(SafeConstructor(LoaderOptions())).load<Any?>(text)
        }.getOrNull() as? Map<*, *> ?: return emptyList()
        val proxies = root["proxies"] as? List<*> ?: return emptyList()
        val out = LinkedHashMap<String, Node>()
        proxies.forEachIndexed { index, item ->
            val map = item as? Map<*, *> ?: return@forEachIndexed
            val type = (map["type"] as? String)?.trim()?.lowercase() ?: return@forEachIndexed
            val proxyType = when (type) {
                "socks5", "socks" -> DesktopProxy.TYPE_SOCKS5
                "http", "https" -> DesktopProxy.TYPE_HTTP
                else -> return@forEachIndexed
            }
            val server = (map["server"] as? String)?.trim().orEmpty()
            val port = (map["port"] as? Number)?.toInt() ?: return@forEachIndexed
            if (server.isBlank() || port !in 1..65535) return@forEachIndexed
            val name = (map["name"] as? String)?.trim()?.takeIf { it.isNotBlank() }
                ?: "节点${index + 1}"
            val user = (map["username"] as? String).orEmpty()
            val password = (map["password"] as? String).orEmpty()
            out[name] = Node(name, proxyType, server, port, user, password)
        }
        return out.values.toList()
    }
}
