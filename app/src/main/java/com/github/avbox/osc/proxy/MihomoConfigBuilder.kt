package com.github.avbox.osc.proxy

import java.io.File

/**
 * 把订阅里可信的部分（节点、分组、provider）和 App 固定策略合成最终 config.yaml。
 * 订阅里的 rules / rule-providers / tun / script / external-ui 等一律丢弃。
 */
internal object MihomoConfigBuilder {

    private val preferredGroupNames = listOf(
        AUTO_GROUP,
        "PROXY",
        "SELECT",
        "Proxy",
        "节点选择",
        "手动选择",
    )

    fun build(
        profile: ClashProfile,
        providerFiles: Map<String, File>,
        settings: ProxySettings,
        mixedPort: Int,
        controllerPort: Int,
        secret: String,
        rulesDir: File,
    ): BuiltConfig {
        val proxies = profile.proxies.mapNotNull { cleanMap(it) }
        val cleanedGroups = profile.groups.mapNotNull { cleanMap(it) }
        val proxyNames = proxies.mapNotNull { it["name"] as? String }.toMutableSet()
        val providerNames = providerFiles.keys.toMutableSet()

        val groups = sanitizeGroups(cleanedGroups, proxyNames, providerNames)

        if (groups.isEmpty()) {
            val fallback = linkedMapOf<String, Any?>(
                "name" to "PROXY",
                "type" to "select",
                "proxies" to (proxyNames.toList() + "DIRECT").distinct(),
            )
            if (providerNames.isNotEmpty()) fallback["use"] = providerNames.toList()
            groups.add(fallback)
        }

        buildAutoGroup(groups, proxyNames, providerNames)?.let { groups.add(0, it) }

        val selectedGroup = chooseGroup(settings.group, groups)
        val providerConfig = buildProviders(profile.providers, providerFiles)

        // 顶层的固定选择器：members 是所有可用分组 + DIRECT。
        // 规则永远 MATCH 到它，所以「换分组」只是 PUT /proxies/AVBOX 改指向，
        // 不需要重建配置、不用重启内核，正在连接也不会被打断。
        val allGroups = ArrayList<Map<String, Any?>>(groups.size + 1)
        allGroups.addAll(groups)
        allGroups.add(
            linkedMapOf<String, Any?>(
                "name" to TOP_GROUP,
                "type" to "select",
                "proxies" to (groups.mapNotNull { it["name"] as? String } + "DIRECT").distinct(),
            ),
        )

        val root = linkedMapOf<String, Any?>(
            "mixed-port" to mixedPort,
            "allow-lan" to false,
            "bind-address" to "127.0.0.1",
            "mode" to "rule",
            "log-level" to "info",
            "external-controller" to "127.0.0.1:$controllerPort",
            "secret" to secret,
            "ipv6" to false,
            "unified-delay" to true,
            "tcp-concurrent" to true,
            "find-process-mode" to "off",
            "profile" to linkedMapOf<String, Any?>(
                "store-selected" to true,
                "store-fake-ip" to false,
            ),
            "dns" to linkedMapOf<String, Any?>(
                "enable" to true,
                "ipv6" to false,
                "enhanced-mode" to "normal",
                "nameserver" to listOf(
                    "https://doh.pub/dns-query",
                    "223.5.5.5",
                    "https://dns.alidns.com/dns-query",
                ),
                "proxy-server-nameserver" to listOf(
                    "https://doh.pub/dns-query",
                    "223.5.5.5",
                ),
            ),
            "proxies" to proxies,
            "proxy-groups" to allGroups,
        )
        if (providerConfig.isNotEmpty()) root["proxy-providers"] = providerConfig

        val rules = ArrayList<Any?>()
        // 强制走代理：用户点名要经过节点的域名/IP，必须排在直连与国内直连之前，
        // 否则会被 RULE-SET 里的国内规则抢成 DIRECT。
        for (domain in settings.proxyDomains.orEmpty()) {
            normalizeDomain(domain)?.let { rules.add("DOMAIN-SUFFIX,$it,$TOP_GROUP") }
        }
        for (ip in settings.proxyIps.orEmpty()) {
            normalizeIp(ip)?.let { rules.add("IP-CIDR,$it,$TOP_GROUP") }
        }
        for (domain in settings.directDomains.orEmpty()) {
            normalizeDomain(domain)?.let { rules.add("DOMAIN-SUFFIX,$it,DIRECT") }
        }
        // 用户直连 IP：与上面的域名规则同级，先于内置规则集生效。
        // 不带 no-resolve —— 和 cn-ip 规则同理，mixed 端口收到的是域名，
        // 带了它这条规则几乎不命中；用户加 IP 往往就是想让解析到它的域名也直连。
        for (ip in settings.directIps.orEmpty()) {
            normalizeIp(ip)?.let { rules.add("IP-CIDR,$it,DIRECT") }
        }
        val ruleProviders = LinkedHashMap<String, Any?>()
        if (settings.domesticDirect) {
            if (File(rulesDir, "cn-domain.mrs").isFile) {
                ruleProviders["avbox-cn-domain"] = linkedMapOf<String, Any?>(
                    "type" to "file",
                    "behavior" to "domain",
                    "format" to "mrs",
                    "path" to "./rules/cn-domain.mrs",
                )
                rules.add("RULE-SET,avbox-cn-domain,DIRECT")
            }
            if (File(rulesDir, "cn-ip.mrs").isFile) {
                ruleProviders["avbox-cn-ip"] = linkedMapOf<String, Any?>(
                    "type" to "file",
                    "behavior" to "ipcidr",
                    "format" to "mrs",
                    "path" to "./rules/cn-ip.mrs",
                )
                // 不能带 no-resolve：mixed 端口收到的是域名，带 no-resolve 时不会为这条 IP 规则做解析，
                // 规则几乎永不命中，国内直连就只剩 domain 规则在起作用。
                rules.add("RULE-SET,avbox-cn-ip,DIRECT")
            }
        }
        rules.add("MATCH,$TOP_GROUP")
        if (ruleProviders.isNotEmpty()) root["rule-providers"] = ruleProviders
        root["rules"] = rules

        val uiGroups = groups.mapNotNull { group ->
            val name = group["name"] as? String ?: return@mapNotNull null
            val type = group["type"] as? String ?: return@mapNotNull null
            val nodes = (group["proxies"] as? List<*>)
                ?.mapNotNull { it as? String }
                ?.distinct()
                .orEmpty()
            ProxyGroup(name = name, type = type, now = null, nodes = nodes)
        }
        return BuiltConfig(
            yaml = LinkParser.dumpYaml(root),
            groups = uiGroups,
            selectedGroup = selectedGroup,
            proxyCount = proxies.size,
        )
    }

    /**
     * 内置「自动选择」：url-test 组，成员是全部节点，内核按 interval 自己测速切到最快的。
     * 放在 groups 最前面，配合 preferredGroupNames 让新配置默认选中它。
     * 订阅里已有同名组时不重复添加（订阅自己的组优先）。
     */
    private fun buildAutoGroup(
        groups: List<Map<String, Any?>>,
        proxyNames: Set<String>,
        providerNames: Set<String>,
    ): Map<String, Any?>? {
        if (groups.any { it["name"] == AUTO_GROUP }) return null
        val members = proxyNames.toList()
        val group = LinkedHashMap<String, Any?>()
        group["name"] = AUTO_GROUP
        group["type"] = "url-test"
        group["url"] = "http://www.gstatic.com/generate_204"
        group["interval"] = 300
        group["tolerance"] = 50
        if (members.isNotEmpty()) group["proxies"] = members
        // 纯 provider 订阅：节点来自 proxy-providers，用 use 引用。
        if (members.isEmpty() && providerNames.isNotEmpty()) {
            group["use"] = providerNames.toList()
        }
        if (members.isEmpty() && providerNames.isEmpty()) return null
        return group
    }

    private fun cleanMap(source: Map<String, Any?>): LinkedHashMap<String, Any?>? {
        val result = LinkedHashMap<String, Any?>()
        for ((key, value) in source) {
            if (key.isBlank() || value == null) continue
            result[key] = cleanValue(value)
        }
        return result.ifEmpty { null }
    }

    private fun cleanValue(value: Any?): Any? {
        return when (value) {
            is Map<*, *> -> {
                val result = LinkedHashMap<String, Any?>()
                for ((key, item) in value) {
                    if (key is String && key.isNotBlank() && item != null) {
                        result[key] = cleanValue(item)
                    }
                }
                result
            }

            is List<*> -> value.mapNotNull { cleanValue(it) }
            else -> value
        }
    }

    /**
     * 归一化用户输入的直连 IP/CIDR：接受 `1.2.3.4`、`1.2.3.0/24`、IPv6 及带前缀的 IPv6。
     * 返回 mihomo IP-CIDR 规则里的地址段，非法输入返回 null。
     * 单 IP 补成 /32（IPv6 补 /128），mihomo 的 IP-CIDR 要求带前缀。
     */
    internal fun normalizeIp(input: String): String? {
        val value = input.trim().lowercase()
        if (value.isEmpty()) return null
        val hasSlash = value.contains('/')
        val addr = value.substringBefore('/')
        val prefix = value.substringAfter('/', "")
        if (addr.isEmpty()) return null
        return if (addr.contains(':')) {
            // IPv6：只允许十六进制段与冒号（含 :: 缩写）
            if (!addr.matches(Regex("[0-9a-f:]+"))) return null
            if (addr.count { it == ':' } < 2) return null
            val p = when {
                hasSlash -> prefix.toIntOrNull()?.takeIf { it in 0..128 } ?: return null
                else -> 128
            }
            "$addr/$p"
        } else {
            val octets = addr.split('.')
            if (octets.size != 4) return null
            for (octet in octets) {
                if (!octet.matches(Regex("\\d{1,3}"))) return null
                if (octet.toIntOrNull()?.let { it in 0..255 } != true) return null
            }
            val normalized = octets.joinToString(".") { it.toInt().toString() }
            val p = when {
                hasSlash -> prefix.toIntOrNull()?.takeIf { it in 0..32 } ?: return null
                else -> 32
            }
            "$normalized/$p"
        }
    }

    internal fun normalizeDomain(input: String): String? {
        var value = input.trim().lowercase()
        if (value.isEmpty()) return null
        value = value.substringAfter("://", value)
        value = value.substringBefore('/')
            .substringBefore('?')
            .substringBefore('#')
            .substringBefore(':')
            .removePrefix("*.")
            .trim('.')
        if (value.isEmpty() || !value.contains('.')) return null
        if (!value.matches(Regex("[a-z0-9.-]+"))) return null
        return value
    }

    private fun sanitizeGroups(
        source: List<Map<String, Any?>>,
        proxyNames: Set<String>,
        providerNames: Set<String>,
    ): MutableList<Map<String, Any?>> {
        val allowedTypes = setOf("select", "url-test", "fallback", "load-balance")
        val filtered = source.filter { raw ->
            val type = (raw["type"] as? String)?.lowercase()
            // 订阅里若已占用 AVBOX 这个名字，丢掉它，避免和顶层选择器重名。
            val name = raw["name"] as? String
            name != TOP_GROUP && type != null && type in allowedTypes
        }
        val existingGroups = filtered.mapNotNull { it["name"] as? String }.toSet()
        val known = HashSet<String>(proxyNames)
        known.addAll(existingGroups)
        known.addAll(listOf("DIRECT", "REJECT", "PASS", "COMPATIBLE", "GLOBAL"))

        val result = ArrayList<Map<String, Any?>>(filtered.size)
        for (raw in filtered) {
            val group = LinkedHashMap(raw)
            if (providerNames.isEmpty()) group.remove("include-all-providers")
            val includeAll = group["include-all"] == true ||
                group["include-all-proxies"] == true ||
                group["include-all-providers"] == true
            val use = (group["use"] as? List<*>)
                ?.mapNotNull { it as? String }
                ?.filter { it in providerNames }
                ?.toMutableList()
            if (use.isNullOrEmpty()) {
                group.remove("use")
            } else {
                group["use"] = use
            }
            val list = (group["proxies"] as? List<*>)
                ?.mapNotNull { it as? String }
                ?.filter { it in known }
                ?.distinct()
                ?.toMutableList()
            if (list != null) group["proxies"] = list
            val hasMembers = !list.isNullOrEmpty() || !use.isNullOrEmpty() || includeAll
            if (!hasMembers) {
                group["proxies"] = (proxyNames.toList() + "DIRECT").distinct()
            }
            result.add(group)
        }
        return result
    }

    private fun chooseGroup(requested: String?, groups: List<Map<String, Any?>>): String {
        val names = groups.mapNotNull { it["name"] as? String }
        if (requested != null && requested in names) return requested
        for (candidate in preferredGroupNames) {
            if (candidate in names) return candidate
        }
        val selectGroup = groups.firstOrNull {
            (it["type"] as? String)?.equals("select", true) == true
        }?.get("name") as? String
        return selectGroup ?: names.firstOrNull() ?: "PROXY"
    }

    private fun buildProviders(
        providers: Map<String, Map<String, Any?>>,
        providerFiles: Map<String, File>,
    ): Map<String, Any?> {
        val result = LinkedHashMap<String, Any?>()
        for ((name, provider) in providers) {
            val file = providerFiles[name] ?: continue
            val item = LinkedHashMap<String, Any?>()
            item["type"] = "file"
            item["path"] = "./providers/${file.name}"
            (provider["filter"] as? String)?.takeIf { it.isNotBlank() }?.let { item["filter"] = it }
            (provider["exclude-filter"] as? String)?.takeIf { it.isNotBlank() }?.let { item["exclude-filter"] = it }
            if (provider["health-check"] is Map<*, *>) item["health-check"] = provider["health-check"]
            if (provider["override"] is Map<*, *>) item["override"] = provider["override"]
            result[name] = item
        }
        return result
    }
}
