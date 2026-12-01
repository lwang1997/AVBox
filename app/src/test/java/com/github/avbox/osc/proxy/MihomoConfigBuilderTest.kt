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
        assertEquals("PROXY", built.selectedGroup)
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
            ProxySettings(domesticDirect = true, directDomains = listOf("xiguazy.tv", "https://img.xiguazypic.com/a")),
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
        // relay 组被丢弃，只剩订阅里的 PROXY 和 App 加的顶层选择器。
        assertEquals(2, groups.size)
        val group = groups[0] as Map<*, *>
        assertEquals("PROXY", group["name"])
        assertEquals("AVBOX", (groups[1] as Map<*, *>)["name"])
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
        assertEquals(listOf("PROXY", "DIRECT"), wrapper["proxies"])
        assertEquals(listOf("MATCH,AVBOX"), (root["rules"] as List<*>).map { it.toString() })
        // 顶层选择器不参与 UI 分组列表
        assertEquals(listOf("PROXY"), built.groups.map { it.name })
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
