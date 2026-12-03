package com.github.avbox.osc.proxy

import com.github.avbox.osc.util.AppLog
import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.constructor.SafeConstructor

// T1：ProfileImporter / MihomoConfigBuilder / ProxyController 在 :app 侧跨模块使用 → public
data class ClashProfile(
    val proxies: List<Map<String, Any?>>,
    val groups: List<Map<String, Any?>>,
    val providers: Map<String, Map<String, Any?>>,
)

/**
 * 只解析我们真正需要的三块：proxies / proxy-groups / proxy-providers。
 * 订阅里的 rules、rule-providers、tun、script、external-ui 等一律不进入运行配置。
 */
object ClashProfileParser {

    private val RESERVED_NAMES = setOf("DIRECT", "REJECT", "PASS", "GLOBAL")

    fun parse(text: String): ClashProfile? {
        val root = try {
            val options = LoaderOptions().apply {
                isAllowDuplicateKeys = false
                maxAliasesForCollections = 50
                codePointLimit = 12 * 1024 * 1024
            }
            val yaml = Yaml(SafeConstructor(options))
            yaml.load<Any?>(text) as? Map<*, *>
        } catch (th: Throwable) {
            AppLog.e("ClashProfileParser", "yaml parse failed", th)
            return null
        }
        if (root == null) return null

        val proxies = parseProxies(root["proxies"])
        val groups = parseGroups(root["proxy-groups"])
        val providers = parseProviders(root["proxy-providers"])
        if (proxies.isEmpty() && providers.isEmpty()) return null
        return ClashProfile(proxies, groups, providers)
    }

    private fun parseProxies(value: Any?): List<Map<String, Any?>> {
        val list = value as? List<*> ?: return emptyList()
        val result = ArrayList<Map<String, Any?>>(list.size)
        val names = HashSet<String>()
        for (item in list) {
            val map = stringMap(item) ?: continue
            val name = map["name"] as? String
            val type = map["type"] as? String
            val server = map["server"] as? String
            val port = intValue(map["port"])
            if (name.isNullOrBlank() || type.isNullOrBlank() || server.isNullOrBlank() || port <= 0) continue
            if (name in RESERVED_NAMES) continue
            if (!names.add(name)) continue
            map["port"] = port
            result.add(map)
        }
        return result
    }

    private fun parseGroups(value: Any?): List<Map<String, Any?>> {
        val list = value as? List<*> ?: return emptyList()
        val result = ArrayList<Map<String, Any?>>(list.size)
        val names = HashSet<String>()
        for (item in list) {
            val map = stringMap(item) ?: continue
            val name = map["name"] as? String
            val type = map["type"] as? String
            if (name.isNullOrBlank() || type.isNullOrBlank()) continue
            if (!names.add(name)) continue
            val proxies = (map["proxies"] as? List<*>)
                ?.mapNotNull { it as? String }
                ?.filter { it.isNotBlank() }
                ?.toMutableList()
            if (proxies != null) map["proxies"] = proxies
            result.add(map)
        }
        return result
    }

    private fun parseProviders(value: Any?): Map<String, Map<String, Any?>> {
        val map = value as? Map<*, *> ?: return emptyMap()
        val result = LinkedHashMap<String, Map<String, Any?>>()
        for ((key, item) in map) {
            val name = key as? String ?: continue
            if (name.isBlank()) continue
            val provider = stringMap(item) ?: continue
            if (provider["url"] !is String && provider["path"] !is String) continue
            result[name] = provider
        }
        return result
    }

    internal fun stringMap(value: Any?): LinkedHashMap<String, Any?>? {
        val map = value as? Map<*, *> ?: return null
        val result = LinkedHashMap<String, Any?>()
        for ((key, item) in map) {
            if (key is String) result[key] = item
        }
        return result
    }

    internal fun intValue(value: Any?): Int {
        return when (value) {
            is Number -> value.toInt()
            is String -> value.trim().toIntOrNull() ?: 0
            else -> 0
        }
    }
}
