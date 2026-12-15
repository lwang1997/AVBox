package com.github.avbox.osc.proxy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.yaml.snakeyaml.Yaml
import java.io.File
import java.nio.file.Files

class MihomoConfigBuilderTest {

    private val profile = ClashProfile(
        proxies = listOf(
            linkedMapOf<String, Any?>(
                "name" to "n1",
                "type" to "ss",
                "server" to "1.2.3.4",
                "port" to 443,
                "cipher" to "aes-256-gcm",
                "password" to "x",
            ),
            linkedMapOf<String, Any?>(
                "name" to "n2",
                "type" to "trojan",
                "server" to "5.6.7.8",
                "port" to 443,
                "password" to "y",
            ),
        ),
        groups = listOf(
            linkedMapOf<String, Any?>(
                "name" to "PROXY",
                "type" to "select",
                "proxies" to listOf("n1", "n2", "DIRECT"),
            ),
        ),
        providers = emptyMap(),
    )

    @Test
    fun domesticDirect_addsRuleSetBeforeMatch() {
        val rulesDir = Files.createTempDirectory("rules").toFile()
        File(rulesDir, "cn-domain.mrs").writeBytes(byteArrayOf(1))
        File(rulesDir, "cn-ip.mrs").writeBytes(byteArrayOf(1))
        val built = build(ProxySettings(domesticDirect = true), rulesDir)
        val root = load(built.yaml)
        val rules = root["rules"] as List<*>
        assertEquals(3, rules.size)
        assertTrue(rules[0].toString().startsWith("RULE-SET,avbox-cn-domain,DIRECT"))
        assertTrue(rules[1].toString().startsWith("RULE-SET,avbox-cn-ip,DIRECT"))
        assertEquals("MATCH,AVBOX", rules[2])
        assertNotNull(root["rule-providers"])
        // 新配置默认选中内置的自动选择组（url-test）。
        assertEquals("自动选择", built.selectedGroup)
        assertEquals(2, built.proxyCount)
    }

    @Test
    fun domesticDirectOff_leavesOnlyMatch() {
        val rulesDir = Files.createTempDirectory("rules").toFile()
        File(rulesDir, "cn-domain.mrs").writeBytes(byteArrayOf(1))
        File(rulesDir, "cn-ip.mrs").writeBytes(byteArrayOf(1))
        val built = build(ProxySettings(domesticDirect = false), rulesDir)
        val root = load(built.yaml)
        val rules = root["rules"] as List<*>
        assertEquals(listOf("MATCH,AVBOX"), rules.map { it.toString() })
        assertEquals(null, root["rule-providers"])
    }

    @Test
    fun missingRuleFiles_fallsBackToMatch() {
        val rulesDir = Files.createTempDirectory("rules").toFile()
        val built = build(ProxySettings(domesticDirect = true), rulesDir)
        val root = load(built.yaml)
        val rules = root["rules"] as List<*>
        assertEquals(listOf("MATCH,AVBOX"), rules.map { it.toString() })
    }

    @Test
    fun directDomains_addRuleBeforeCnRules() {
        val rulesDir = Files.createTempDirectory("rules").toFile()
        File(rulesDir, "cn-domain.mrs").writeBytes(byteArrayOf(1))
        File(rulesDir, "cn-ip.mrs").writeBytes(byteArrayOf(1))
        val built = build(
            ProxySettings(
                domesticDirect = true,
                directDomains = listOf("xiguazy.tv", "https://img.xiguazypic.com/a"),
            ),
            rulesDir,
        )
        val root = load(built.yaml)
        val rules = (root["rules"] as List<*>).map { it.toString() }
        assertEquals("DOMAIN-SUFFIX,xiguazy.tv,DIRECT", rules[0])
        assertEquals("DOMAIN-SUFFIX,img.xiguazypic.com,DIRECT", rules[1])
    }

    @Test
    fun normalizeDomain_handlesUrlAndWildcard() {
        assertEquals("example.com", MihomoConfigBuilder.normalizeDomain("https://example.com/path?a=1"))
        assertEquals("example.com", MihomoConfigBuilder.normalizeDomain("*.example.com"))
        assertEquals(null, MihomoConfigBuilder.normalizeDomain("not a domain"))
    }

    @Test
    fun relayGroup_isDropped() {
        val relayProfile = profile.copy(
            groups = listOf(
                linkedMapOf<String, Any?>(
                    "name" to "RELAY",
                    "type" to "relay",
                    "proxies" to listOf("n1", "n2"),
                ),
            ),
        )
        val rulesDir = Files.createTempDirectory("rules").toFile()
        val built = MihomoConfigBuilder.build(
            profile = relayProfile,
            providerFiles = emptyMap(),
            settings = ProxySettings(),
            mixedPort = 12345,
            controllerPort = 12346,
            secret = "s",
            rulesDir = rulesDir,
        )
        val root = load(built.yaml)
        val groups = root["proxy-groups"] as List<*>
        // relay 组被丢弃；剩下内置自动选择、订阅的 PROXY、顶层选择器 AVBOX。
        assertEquals(3, groups.size)
        assertEquals("自动选择", (groups[0] as Map<*, *>)["name"])
        assertEquals("PROXY", (groups[1] as Map<*, *>)["name"])
        assertEquals("AVBOX", (groups[2] as Map<*, *>)["name"])
    }

    @Test
    fun topGroup_wrapsAllGroupsAndOwnsMatchRule() {
        val rulesDir = Files.createTempDirectory("rules").toFile()
        val built = build(ProxySettings(domesticDirect = false), rulesDir)
        val root = load(built.yaml)
        val groups = root["proxy-groups"] as List<*>
        val wrapper = groups.map { it as Map<*, *> }.first { it["name"] == "AVBOX" }
        assertEquals("select", wrapper["type"])
        // 切分组只改这个选择器的指向，规则里的 MATCH 永远不变，所以不用重启内核。
        assertEquals(listOf("自动选择", "PROXY", "DIRECT"), wrapper["proxies"])
        assertEquals(listOf("MATCH,AVBOX"), (root["rules"] as List<*>).map { it.toString() })
        // 顶层选择器不参与 UI 分组列表
        assertEquals(listOf("自动选择", "PROXY"), built.groups.map { it.name })
    }

    @Test
    fun normalizeIp_handlesIpv4CidrAndIpv6() {
        assertEquals("1.2.3.4/32", MihomoConfigBuilder.normalizeIp("1.2.3.4"))
        assertEquals("10.0.0.0/24", MihomoConfigBuilder.normalizeIp("10.0.0.0/24"))
        // 前导零归一，避免 mihomo 把 010 当八进制
        assertEquals("1.2.3.4/32", MihomoConfigBuilder.normalizeIp("001.002.003.004"))
        assertEquals("2001:db8::1/128", MihomoConfigBuilder.normalizeIp("2001:db8::1"))
        assertEquals("2001:db8::/32", MihomoConfigBuilder.normalizeIp("2001:db8::/32"))
        assertEquals(null, MihomoConfigBuilder.normalizeIp("999.1.1.1"))
        assertEquals(null, MihomoConfigBuilder.normalizeIp("1.2.3.4/33"))
        assertEquals(null, MihomoConfigBuilder.normalizeIp("1.2.3"))
        assertEquals(null, MihomoConfigBuilder.normalizeIp("example.com"))
        assertEquals(null, MihomoConfigBuilder.normalizeIp("1.2.3.4/abc"))
        assertEquals(null, MihomoConfigBuilder.normalizeIp(""))
    }

    @Test
    fun directIps_addIpCidrRulesBeforeRuleSet() {
        val rulesDir = Files.createTempDirectory("rules").toFile()
        File(rulesDir, "cn-domain.mrs").writeBytes(byteArrayOf(1))
        val built = build(
            ProxySettings(
                domesticDirect = true,
                directDomains = listOf("xiguazy.tv"),
                directIps = listOf("1.2.3.4", "10.0.0.0/24"),
            ),
            rulesDir,
        )
        val rules = (load(built.yaml)["rules"] as List<*>).map { it.toString() }
        assertEquals("DOMAIN-SUFFIX,xiguazy.tv,DIRECT", rules[0])
        assertEquals("IP-CIDR,1.2.3.4/32,DIRECT", rules[1])
        assertEquals("IP-CIDR,10.0.0.0/24,DIRECT", rules[2])
        // 用户规则先于内置规则集
        assertTrue(rules[3].startsWith("RULE-SET,avbox-cn-domain"))
        assertEquals("MATCH,AVBOX", rules.last())
    }

    @Test
    fun directIps_invalidSkippedSilently() {
        val rulesDir = Files.createTempDirectory("rules").toFile()
        val built = build(
            ProxySettings(
                domesticDirect = false,
                directIps = listOf("not-an-ip", "8.8.8.8"),
            ),
            rulesDir,
        )
        val rules = (load(built.yaml)["rules"] as List<*>).map { it.toString() }
        assertEquals(listOf("IP-CIDR,8.8.8.8/32,DIRECT", "MATCH,AVBOX"), rules)
    }

    @Test
    fun forceProxyRules_comeBeforeDirectAndCnRules() {
        val rulesDir = Files.createTempDirectory("rules").toFile()
        File(rulesDir, "cn-domain.mrs").writeBytes(byteArrayOf(1))
        val built = build(
            ProxySettings(
                domesticDirect = true,
                proxyDomains = listOf("example.com"),
                proxyIps = listOf("1.2.3.4"),
                directDomains = listOf("xiguazy.tv"),
            ),
            rulesDir,
        )
        val rules = (load(built.yaml)["rules"] as List<*>).map { it.toString() }
        // 强制代理先于直连与国内直连，否则会被 DIRECT 抢走。
        assertEquals("DOMAIN-SUFFIX,example.com,AVBOX", rules[0])
        assertEquals("IP-CIDR,1.2.3.4/32,AVBOX", rules[1])
        assertEquals("DOMAIN-SUFFIX,xiguazy.tv,DIRECT", rules[2])
        assertTrue(rules[3].startsWith("RULE-SET,avbox-cn-domain"))
    }

    @Test
    fun forceProxyRules_invalidEntriesSkipped() {
        val rulesDir = Files.createTempDirectory("rules").toFile()
        val built = build(
            ProxySettings(
                domesticDirect = false,
                proxyDomains = listOf("not a domain"),
                proxyIps = listOf("not-an-ip", "8.8.8.8"),
            ),
            rulesDir,
        )
        val rules = (load(built.yaml)["rules"] as List<*>).map { it.toString() }
        assertEquals(listOf("IP-CIDR,8.8.8.8/32,AVBOX", "MATCH,AVBOX"), rules)
    }

    @Test
    fun autoGroup_urlTestAddedFirstWithAllProxies() {
        val built = build(ProxySettings(), Files.createTempDirectory("rules").toFile())
        val root = load(built.yaml)
        val groups = root["proxy-groups"] as List<*>
        val auto = groups.map { it as Map<*, *> }.first { it["name"] == "自动选择" }
        assertEquals("url-test", auto["type"])
        assertEquals("http://www.gstatic.com/generate_204", auto["url"])
        assertEquals(listOf("n1", "n2"), auto["proxies"])
        // 内置组排第一，新配置默认选它。
        assertEquals("自动选择", (groups[0] as Map<*, *>)["name"])
    }

    @Test
    fun autoGroup_skippedWhenSubscriptionHasSameName() {
        val profileWithAuto = profile.copy(
            groups = profile.groups + linkedMapOf<String, Any?>(
                "name" to "自动选择",
                "type" to "select",
                "proxies" to listOf("n1", "n2"),
            ),
        )
        val built = MihomoConfigBuilder.build(
            profile = profileWithAuto,
            providerFiles = emptyMap(),
            settings = ProxySettings(),
            mixedPort = 12345,
            controllerPort = 12346,
            secret = "s",
            rulesDir = Files.createTempDirectory("rules").toFile(),
        )
        val root = load(built.yaml)
        val groups = root["proxy-groups"] as List<*>
        val autos = groups.map { it as Map<*, *> }.filter { it["name"] == "自动选择" }
        assertEquals(1, autos.size)
        // 订阅自己的组保留原类型，不被内置 url-test 覆盖。
        assertEquals("select", autos[0]["type"])
    }

    @Test
    fun providerOnly_leavesGroupForProvider() {
        val providerProfile = ClashProfile(
            proxies = emptyList(),
            groups = listOf(
                linkedMapOf<String, Any?>(
                    "name" to "PROXY",
                    "type" to "select",
                    "use" to listOf("sub"),
                ),
            ),
            providers = mapOf(
                "sub" to linkedMapOf<String, Any?>(
                    "type" to "http",
                    "url" to "https://example.com/sub.yaml",
                ),
            ),
        )
        val rulesDir = Files.createTempDirectory("rules").toFile()
        val providerFile = Files.createTempFile("provider", ".yaml").toFile()
        val built = MihomoConfigBuilder.build(
            profile = providerProfile,
            providerFiles = mapOf("sub" to providerFile),
            settings = ProxySettings(),
            mixedPort = 12345,
            controllerPort = 12346,
            secret = "s",
            rulesDir = rulesDir,
        )
        val root = load(built.yaml)
        val providers = root["proxy-providers"] as Map<*, *>
        assertTrue(providers.containsKey("sub"))
        val provider = providers["sub"] as Map<*, *>
        assertEquals("file", provider["type"])
        assertEquals("./providers/${providerFile.name}", provider["path"])
    }

    private fun build(settings: ProxySettings, rulesDir: File): BuiltConfig {
        return MihomoConfigBuilder.build(
            profile = profile,
            providerFiles = emptyMap(),
            settings = settings,
            mixedPort = 12345,
            controllerPort = 12346,
            secret = "secret",
            rulesDir = rulesDir,
        )
    }

    private fun load(yaml: String): Map<*, *> {
        return Yaml().load<Any?>(yaml) as Map<*, *>
    }
}
