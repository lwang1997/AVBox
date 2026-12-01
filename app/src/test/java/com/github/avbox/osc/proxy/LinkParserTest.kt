package com.github.avbox.osc.proxy

import android.app.Application
import android.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LinkParserTest {

    @Test
    fun vlessReality_isConverted() {
        val link = "vless://11111111-2222-3333-4444-555555555555@example.com:443" +
            "?encryption=none&security=reality&sni=example.com&fp=chrome" +
            "&pbk=PUBLIC_KEY&sid=abcd&type=tcp&flow=xtls-rprx-vision#Reality"
        val result = LinkParser.parse(link)
        assertTrue(result.errors.isEmpty())
        val node = result.nodes.single()
        assertEquals("vless", node["type"])
        assertEquals("example.com", node["server"])
        assertEquals(443, node["port"])
        assertEquals(true, node["tls"])
        assertEquals("xtls-rprx-vision", node["flow"])
        assertNotNull(node["reality-opts"])
        assertEquals("Reality", node["name"])
    }

    @Test
    fun vmess_isConverted() {
        val json = """
            {"v":"2","ps":"Node A","add":"1.2.3.4","port":"443","id":"uuid-1",
             "aid":"0","scy":"auto","net":"ws","host":"cdn.example.com",
             "path":"/ws","tls":"tls","sni":"cdn.example.com"}
        """.trimIndent()
        val encoded = Base64.encodeToString(json.toByteArray(), Base64.NO_WRAP or Base64.URL_SAFE)
        val result = LinkParser.parse("vmess://$encoded")
        assertTrue(result.errors.isEmpty())
        val node = result.nodes.single()
        assertEquals("vmess", node["type"])
        assertEquals("1.2.3.4", node["server"])
        assertEquals(443, node["port"])
        assertEquals("Node A", node["name"])
        assertEquals("ws", node["network"])
        assertEquals(true, node["tls"])
    }

    @Test
    fun shadowsocks_isConverted() {
        val user = Base64.encodeToString("aes-256-gcm:secret".toByteArray(), Base64.NO_WRAP)
        val result = LinkParser.parse("ss://$user@1.2.3.4:8388#SS")
        assertTrue(result.errors.isEmpty())
        val node = result.nodes.single()
        assertEquals("ss", node["type"])
        assertEquals("aes-256-gcm", node["cipher"])
        assertEquals("secret", node["password"])
        assertEquals("SS", node["name"])
    }

    @Test
    fun hysteria2_isConverted() {
        val link = "hysteria2://pass@example.com:8443?sni=example.com&insecure=1&obfs=salamander&obfs-password=x#HY2"
        val result = LinkParser.parse(link)
        assertTrue(result.errors.isEmpty())
        val node = result.nodes.single()
        assertEquals("hysteria2", node["type"])
        assertEquals("pass", node["password"])
        assertEquals(true, node["skip-cert-verify"])
        assertEquals("salamander", node["obfs"])
    }

    @Test
    fun base64LinkList_isImported() {
        val plain = "vless://uuid@a.example.com:443?security=tls&sni=a.example.com#A\n" +
            "trojan://pass@b.example.com:443?sni=b.example.com#B"
        val encoded = Base64.encodeToString(plain.toByteArray(), Base64.NO_WRAP)
        val imported = ProfileImporter.normalize(encoded)
        assertEquals(ProfileKind.LINKS, imported.kind)
        assertEquals(2, imported.nodeCount)
        assertTrue(imported.yaml.contains("proxies:"))
    }

    @Test
    fun clashYaml_isDetected() {
        val yaml = """
            proxies:
              - name: n1
                type: ss
                server: 1.2.3.4
                port: 443
                cipher: aes-256-gcm
                password: x
            proxy-groups:
              - name: PROXY
                type: select
                proxies: [n1, DIRECT]
        """.trimIndent()
        val imported = ProfileImporter.normalize(yaml)
        assertEquals(ProfileKind.CLASH, imported.kind)
        assertEquals(1, imported.nodeCount)
    }
}
