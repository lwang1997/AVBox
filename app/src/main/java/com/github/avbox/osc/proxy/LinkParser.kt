package com.github.avbox.osc.proxy

import android.net.Uri
import android.util.Base64
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.yaml.snakeyaml.DumperOptions
import org.yaml.snakeyaml.Yaml
import java.net.URLDecoder

internal data class LinkParseResult(
    val nodes: List<Map<String, Any?>>,
    val errors: List<String>,
)

/**
 * 把 vmess/vless/trojan/ss/hysteria2/tuic/socks 分享链接转成 mihomo 的 proxies 结构。
 * 这里不实现协议，只做格式转换；真正的连接由内核完成。
 */
internal object LinkParser {

    private val schemes = listOf(
        "vmess://",
        "vless://",
        "trojan://",
        "ss://",
        "hysteria2://",
        "hy2://",
        "tuic://",
        "socks5://",
        "socks://",
        "http://",
        "https://",
    )

    fun looksLikeLink(text: String): Boolean {
        return text.lineSequence().any { line ->
            val value = line.trim()
            schemes.any { value.startsWith(it, ignoreCase = true) }
        }
    }

    fun parse(text: String): LinkParseResult {
        val nodes = ArrayList<Map<String, Any?>>()
        val errors = ArrayList<String>()
        val names = HashSet<String>()
        text.lineSequence().forEachIndexed { index, rawLine ->
            var line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#") || line.startsWith("//")) return@forEachIndexed
            val hash = line.indexOf('#')
            val body = if (hash >= 0) line.substring(0, hash) else line
            // 订阅里经常带备注，不参与协议判断
            if (body.isEmpty()) return@forEachIndexed
            try {
                val node = LinkedHashMap(parseOne(line))
                val name = uniqueName(node["name"] as? String ?: "node", names)
                node["name"] = name
                nodes.add(node)
            } catch (th: Throwable) {
                val message = th.message?.takeIf { it.isNotBlank() } ?: "无法解析"
                errors.add("第 ${index + 1} 行: $message")
            }
        }
        return LinkParseResult(nodes, errors)
    }

    fun toClashYaml(nodes: List<Map<String, Any?>>): String {
        val names = nodes.mapNotNull { it["name"] as? String }.toMutableList()
        if ("DIRECT" !in names) names.add("DIRECT")
        val root = linkedMapOf<String, Any?>(
            "proxies" to nodes,
            "proxy-groups" to listOf(
                linkedMapOf<String, Any?>(
                    "name" to "PROXY",
                    "type" to "select",
                    "proxies" to names,
                ),
            ),
        )
        return dumpYaml(root)
    }

    fun dumpYaml(root: Any?): String {
        val options = DumperOptions().apply {
            defaultFlowStyle = DumperOptions.FlowStyle.BLOCK
            isPrettyFlow = true
            indent = 2
            width = 100
        }
        return Yaml(options).dump(root)
    }

    fun decodeBase64(value: String): String? {
        val cleaned = value.trim()
        if (cleaned.isEmpty()) return null
        val candidates = listOf(
            Base64.NO_WRAP or Base64.URL_SAFE or Base64.NO_PADDING,
            Base64.NO_WRAP or Base64.NO_PADDING,
            Base64.DEFAULT,
        )
        for (flags in candidates) {
            try {
                val text = String(Base64.decode(cleaned, flags), Charsets.UTF_8)
                if (text.isNotBlank() && text.none { it == '\uFFFD' }) return text
            } catch (_: Throwable) {
                // try next
            }
        }
        return null
    }

    private fun parseOne(link: String): Map<String, Any?> {
        val lower = link.lowercase()
        return when {
            lower.startsWith("vmess://") -> parseVmess(link)
            lower.startsWith("vless://") -> parseVless(link)
            lower.startsWith("trojan://") -> parseTrojan(link)
            lower.startsWith("ss://") -> parseShadowsocks(link)
            lower.startsWith("hysteria2://") || lower.startsWith("hy2://") -> parseHysteria2(link)
            lower.startsWith("tuic://") -> parseTuic(link)
            lower.startsWith("socks5://") || lower.startsWith("socks://") -> parseSocks(link)
            lower.startsWith("http://") || lower.startsWith("https://") -> parseHttp(link)
            else -> throw IllegalArgumentException("不支持的协议")
        }
    }

    private fun parseVmess(link: String): Map<String, Any?> {
        val payload = link.substringAfter("://")
        val jsonText = decodeBase64(payload) ?: throw IllegalArgumentException("vmess 内容不是有效 Base64")
        val json = try {
            JsonParser.parseString(jsonText).asJsonObject
        } catch (th: Throwable) {
            throw IllegalArgumentException("vmess 内容不是有效 JSON")
        }
        val server = json.string("add") ?: throw IllegalArgumentException("缺少服务器地址")
        val port = json.int("port")
        if (port <= 0) throw IllegalArgumentException("端口无效")
        val uuid = json.string("id") ?: throw IllegalArgumentException("缺少 UUID")
        val network = json.string("net")?.lowercase() ?: "tcp"
        val host = json.string("host")
        val path = json.string("path")
        val tls = json.string("tls")?.equals("tls", true) == true || json.boolean("tls")
        val node = linkedMapOf<String, Any?>(
            "name" to (json.string("ps") ?: "$server:$port"),
            "type" to "vmess",
            "server" to server,
            "port" to port,
            "uuid" to uuid,
            "alterId" to json.int("aid"),
            "cipher" to (json.string("scy") ?: "auto"),
            "udp" to true,
        )
        if (tls) {
            node["tls"] = true
            node["servername"] = json.string("sni") ?: host ?: server
        }
        if (network == "ws") {
            node["network"] = "ws"
            node["ws-opts"] = wsOptions(path, host)
        } else if (network == "grpc") {
            node["network"] = "grpc"
            node["grpc-opts"] = linkedMapOf<String, Any?>(
                "grpc-service-name" to (path ?: host ?: ""),
            )
        } else if (network.isNotBlank() && network != "tcp") {
            node["network"] = network
        }
        if (json.boolean("allowInsecure") || json.boolean("skip-cert-verify")) {
            node["skip-cert-verify"] = true
        }
        json.string("alpn")?.takeIf { it.isNotBlank() }?.let { node["alpn"] = it.split(',') }
        return node
    }

    private fun parseVless(link: String): Map<String, Any?> {
        val uri = Uri.parse(link)
        val uuid = uri.userInfo ?: throw IllegalArgumentException("缺少 UUID")
        val server = uri.host ?: throw IllegalArgumentException("缺少服务器地址")
        val port = uri.port
        if (port <= 0) throw IllegalArgumentException("端口无效")
        val query = queryMap(uri)
        val security = query["security"]?.lowercase() ?: "none"
        val tls = security == "tls" || security == "reality"
        val network = (query["type"] ?: "tcp").lowercase()
        val host = query["host"]
        val path = query["path"]
        val node = linkedMapOf<String, Any?>(
            "name" to fragmentName(uri, server, port),
            "type" to "vless",
            "server" to server,
            "port" to port,
            "uuid" to uuid,
            "udp" to true,
        )
        if (tls) {
            node["tls"] = true
            node["servername"] = query["sni"] ?: host ?: server
        }
        query["fp"]?.takeIf { it.isNotBlank() }?.let { node["client-fingerprint"] = it }
        query["flow"]?.takeIf { it.isNotBlank() }?.let { node["flow"] = it }
        if (security == "reality") {
            val publicKey = query["pbk"]
            if (!publicKey.isNullOrBlank()) {
                node["reality-opts"] = linkedMapOf<String, Any?>(
                    "public-key" to publicKey,
                    "short-id" to (query["sid"] ?: ""),
                )
            }
        }
        when (network) {
            "ws" -> {
                node["network"] = "ws"
                node["ws-opts"] = wsOptions(path, host)
            }

            "grpc" -> {
                node["network"] = "grpc"
                node["grpc-opts"] = linkedMapOf<String, Any?>(
                    "grpc-service-name" to (query["serviceName"] ?: path ?: ""),
                )
            }

            "http", "h2" -> {
                node["network"] = "http"
                node["http-opts"] = linkedMapOf<String, Any?>(
                    "path" to listOf(path ?: "/"),
                    "headers" to linkedMapOf("Host" to listOf(host ?: server)),
                )
            }

            "tcp", "" -> Unit
            else -> node["network"] = network
        }
        if (query["allowInsecure"] == "1" || query["allowInsecure"] == "true") {
            node["skip-cert-verify"] = true
        }
        query["alpn"]?.takeIf { it.isNotBlank() }?.let { node["alpn"] = it.split(',') }
        return node
    }

    private fun parseTrojan(link: String): Map<String, Any?> {
        val uri = Uri.parse(link)
        val password = uri.userInfo ?: throw IllegalArgumentException("缺少密码")
        val server = uri.host ?: throw IllegalArgumentException("缺少服务器地址")
        val port = uri.port
        if (port <= 0) throw IllegalArgumentException("端口无效")
        val query = queryMap(uri)
        val network = (query["type"] ?: "tcp").lowercase()
        val node = linkedMapOf<String, Any?>(
            "name" to fragmentName(uri, server, port),
            "type" to "trojan",
            "server" to server,
            "port" to port,
            "password" to password,
            "udp" to true,
        )
        node["sni"] = query["sni"] ?: query["peer"] ?: server
        if (network == "ws") {
            node["network"] = "ws"
            node["ws-opts"] = wsOptions(query["path"], query["host"])
        } else if (network == "grpc") {
            node["network"] = "grpc"
            node["grpc-opts"] = linkedMapOf<String, Any?>(
                "grpc-service-name" to (query["serviceName"] ?: ""),
            )
        } else if (network.isNotBlank() && network != "tcp") {
            node["network"] = network
        }
        if (query["allowInsecure"] == "1" || query["allowInsecure"] == "true") {
            node["skip-cert-verify"] = true
        }
        query["alpn"]?.takeIf { it.isNotBlank() }?.let { node["alpn"] = it.split(',') }
        return node
    }

    private fun parseShadowsocks(link: String): Map<String, Any?> {
        val raw = link.substringAfter("://")
        val fragment = raw.substringAfter('#', "")
        val name = if (fragment.isNotBlank()) URLDecoder.decode(fragment, "UTF-8") else null
        val beforeHash = if ('#' in raw) raw.substringBefore('#') else raw
        val queryText = if ('?' in beforeHash) beforeHash.substringAfter('?') else ""
        val authority = beforeHash.substringBefore('?')
        val at = authority.lastIndexOf('@')
        val methodAndPassword: String
        val hostPart: String
        if (at >= 0) {
            val userPart = authority.substring(0, at)
            hostPart = authority.substring(at + 1)
            methodAndPassword = decodeBase64(userPart) ?: URLDecoder.decode(userPart, "UTF-8")
        } else {
            val decoded = decodeBase64(authority) ?: URLDecoder.decode(authority, "UTF-8")
            val split = decoded.lastIndexOf('@')
            if (split < 0) throw IllegalArgumentException("ss 内容缺少服务器信息")
            methodAndPassword = decoded.substring(0, split)
            hostPart = decoded.substring(split + 1)
        }
        val colon = methodAndPassword.indexOf(':')
        if (colon <= 0 || colon >= methodAndPassword.length - 1) {
            throw IllegalArgumentException("ss 缺少加密方式或密码")
        }
        val method = methodAndPassword.substring(0, colon)
        val password = methodAndPassword.substring(colon + 1)
        val (server, port) = hostPort(hostPart, 8388)
        val query = parseQuery(queryText)
        val node = linkedMapOf<String, Any?>(
            "name" to (name ?: "$server:$port"),
            "type" to "ss",
            "server" to server,
            "port" to port,
            "cipher" to method,
            "password" to password,
            "udp" to true,
        )
        applySsPlugin(node, query["plugin"])
        return node
    }

    private fun parseHysteria2(link: String): Map<String, Any?> {
        val uri = Uri.parse(link)
        val password = uri.userInfo ?: throw IllegalArgumentException("缺少密码")
        val server = uri.host ?: throw IllegalArgumentException("缺少服务器地址")
        val port = uri.port
        if (port <= 0) throw IllegalArgumentException("端口无效")
        val query = queryMap(uri)
        val node = linkedMapOf<String, Any?>(
            "name" to fragmentName(uri, server, port),
            "type" to "hysteria2",
            "server" to server,
            "port" to port,
            "password" to password,
        )
        node["sni"] = query["sni"] ?: server
        if (query["insecure"] == "1" || query["insecure"] == "true") {
            node["skip-cert-verify"] = true
        }
        query["obfs"]?.takeIf { it.isNotBlank() }?.let { node["obfs"] = it }
        query["obfs-password"]?.takeIf { it.isNotBlank() }?.let { node["obfs-password"] = it }
        query["up"]?.takeIf { it.isNotBlank() }?.let { node["up"] = it }
        query["down"]?.takeIf { it.isNotBlank() }?.let { node["down"] = it }
        return node
    }

    private fun parseTuic(link: String): Map<String, Any?> {
        val uri = Uri.parse(link)
        val userInfo = uri.userInfo ?: throw IllegalArgumentException("缺少 UUID/密码")
        val separator = userInfo.indexOf(':')
        if (separator <= 0) throw IllegalArgumentException("tuic 需要 uuid:password")
        val uuid = userInfo.substring(0, separator)
        val password = userInfo.substring(separator + 1)
        val server = uri.host ?: throw IllegalArgumentException("缺少服务器地址")
        val port = uri.port
        if (port <= 0) throw IllegalArgumentException("端口无效")
        val query = queryMap(uri)
        val node = linkedMapOf<String, Any?>(
            "name" to fragmentName(uri, server, port),
            "type" to "tuic",
            "server" to server,
            "port" to port,
            "uuid" to uuid,
            "password" to password,
        )
        node["sni"] = query["sni"] ?: server
        query["alpn"]?.takeIf { it.isNotBlank() }?.let { node["alpn"] = it.split(',') }
        query["congestion_control"]?.takeIf { it.isNotBlank() }?.let { node["congestion-controller"] = it }
        query["udp_relay_mode"]?.takeIf { it.isNotBlank() }?.let { node["udp-relay-mode"] = it }
        if (query["allow_insecure"] == "1" || query["allow_insecure"] == "true") {
            node["skip-cert-verify"] = true
        }
        return node
    }

    private fun parseSocks(link: String): Map<String, Any?> {
        val uri = Uri.parse(link)
        val server = uri.host ?: throw IllegalArgumentException("缺少服务器地址")
        val port = uri.port
        if (port <= 0) throw IllegalArgumentException("端口无效")
        val node = linkedMapOf<String, Any?>(
            "name" to fragmentName(uri, server, port),
            "type" to "socks5",
            "server" to server,
            "port" to port,
        )
        uri.userInfo?.let { info ->
            val colon = info.indexOf(':')
            if (colon > 0) {
                node["username"] = info.substring(0, colon)
                node["password"] = info.substring(colon + 1)
            }
        }
        return node
    }

    private fun parseHttp(link: String): Map<String, Any?> {
        val uri = Uri.parse(link)
        val server = uri.host ?: throw IllegalArgumentException("缺少服务器地址")
        val port = uri.port
        val userInfo = uri.userInfo
        // http(s):// 很容易和订阅地址混淆：只有带认证信息时才当作代理节点
        if (userInfo.isNullOrBlank() || port <= 0) {
            throw IllegalArgumentException("http 代理需要 user:pass@host:port")
        }
        val colon = userInfo.indexOf(':')
        if (colon <= 0) throw IllegalArgumentException("http 代理认证格式应为 user:pass")
        val node = linkedMapOf<String, Any?>(
            "name" to fragmentName(uri, server, port),
            "type" to "http",
            "server" to server,
            "port" to port,
            "username" to userInfo.substring(0, colon),
            "password" to userInfo.substring(colon + 1),
        )
        if (uri.scheme.equals("https", true)) node["tls"] = true
        return node
    }

    private fun applySsPlugin(node: MutableMap<String, Any?>, plugin: String?) {
        if (plugin.isNullOrBlank()) return
        val parts = plugin.split(';')
        val name = parts.first().trim().lowercase()
        val options = LinkedHashMap<String, String>()
        for (part in parts.drop(1)) {
            val idx = part.indexOf('=')
            if (idx > 0) options[part.substring(0, idx)] = part.substring(idx + 1)
        }
        when (name) {
            "obfs-local", "simple-obfs", "obfs" -> {
                node["plugin"] = "obfs"
                node["plugin-opts"] = linkedMapOf<String, Any?>(
                    "mode" to (options["obfs"] ?: "http"),
                    "host" to (options["obfs-host"] ?: ""),
                )
            }

            "v2ray-plugin", "v2ray" -> {
                node["plugin"] = "v2ray-plugin"
                node["plugin-opts"] = linkedMapOf<String, Any?>(
                    "mode" to (options["mode"] ?: "websocket"),
                    "host" to (options["host"] ?: ""),
                    "path" to (options["path"] ?: "/"),
                    "tls" to (options["tls"] == "true" || options.containsKey("tls")),
                    "skip-cert-verify" to (options["skip-cert-verify"] == "true"),
                )
            }
        }
    }

    private fun wsOptions(path: String?, host: String?): Map<String, Any?> {
        val options = linkedMapOf<String, Any?>(
            "path" to (path?.takeIf { it.isNotBlank() } ?: "/"),
        )
        if (!host.isNullOrBlank()) {
            options["headers"] = linkedMapOf("Host" to host)
        }
        return options
    }

    private fun queryMap(uri: Uri): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        try {
            uri.queryParameterNames.forEach { key ->
                uri.getQueryParameter(key)?.let { result[key] = it }
            }
        } catch (_: Throwable) {
            // ignore malformed query
        }
        return result
    }

    private fun parseQuery(query: String): Map<String, String> {
        if (query.isBlank()) return emptyMap()
        val result = LinkedHashMap<String, String>()
        for (part in query.split('&')) {
            if (part.isBlank()) continue
            val idx = part.indexOf('=')
            val key = if (idx >= 0) part.substring(0, idx) else part
            val value = if (idx >= 0) part.substring(idx + 1) else ""
            result[URLDecoder.decode(key, "UTF-8")] = URLDecoder.decode(value, "UTF-8")
        }
        return result
    }

    private fun hostPort(value: String, defaultPort: Int): Pair<String, Int> {
        val hostPart = value.substringBefore('/').substringBefore('?')
        if (hostPart.startsWith("[")) {
            val end = hostPart.indexOf(']')
            if (end <= 0) throw IllegalArgumentException("IPv6 地址格式错误")
            val host = hostPart.substring(1, end)
            val port = hostPart.substring(end + 1).removePrefix(":").toIntOrNull() ?: defaultPort
            return host to port
        }
        val colon = hostPart.lastIndexOf(':')
        if (colon <= 0) return hostPart to defaultPort
        return hostPart.substring(0, colon) to (hostPart.substring(colon + 1).toIntOrNull() ?: defaultPort)
    }

    private fun fragmentName(uri: Uri, server: String, port: Int): String {
        val fragment = uri.fragment
        return if (!fragment.isNullOrBlank()) URLDecoder.decode(fragment, "UTF-8") else "$server:$port"
    }

    private fun uniqueName(name: String, used: MutableSet<String>): String {
        val base = name.ifBlank { "node" }
        var candidate = base
        var index = 2
        while (!used.add(candidate)) {
            candidate = "$base ($index)"
            index++
        }
        return candidate
    }

    private fun JsonObject.string(key: String): String? {
        val value = get(key) ?: return null
        if (value.isJsonNull) return null
        return try {
            value.asString
        } catch (_: Throwable) {
            null
        }
    }

    private fun JsonObject.int(key: String): Int {
        val value = get(key) ?: return 0
        if (value.isJsonNull) return 0
        return try {
            value.asInt
        } catch (_: Throwable) {
            0
        }
    }

    private fun JsonObject.boolean(key: String): Boolean {
        val value = get(key) ?: return false
        if (value.isJsonNull) return false
        return try {
            value.asBoolean
        } catch (_: Throwable) {
            false
        }
    }
}
