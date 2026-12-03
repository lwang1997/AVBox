package com.github.avbox.osc.proxy

import com.github.avbox.osc.util.AppLog
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.net.Proxy
import java.util.concurrent.TimeUnit

/**
 * 本地 mihomo 的外部控制器 API（只监听 127.0.0.1）。
 */
// T1：ProxyController 在 :app 侧跨模块使用 → public
class EngineApi(
    private val port: Int,
    private val secret: String,
) {

    private val client = OkHttpClient.Builder()
        .proxy(Proxy.NO_PROXY)
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .callTimeout(10, TimeUnit.SECONDS)
        .build()

    private val base = "http://127.0.0.1:$port"

    fun version(): String? {
        return try {
            val root = get(base + "/version") ?: return null
            root.get("version")?.asString
        } catch (_: Throwable) {
            null
        }
    }

    fun proxies(): List<ProxyGroup> {
        val root = get("$base/proxies") ?: return emptyList()
        val map = root.getAsJsonObject("proxies") ?: return emptyList()
        val result = ArrayList<ProxyGroup>()
        for ((name, value) in map.entrySet()) {
            // GLOBAL 是内核内置的；AVBOX 是 App 自己的顶层选择器，不参与分组列表展示。
            if (name == "GLOBAL" || name == TOP_GROUP) continue
            val item = value as? JsonObject ?: continue
            val type = item.get("type")?.takeIf { !it.isJsonNull }?.asString ?: continue
            if (!isGroupType(type)) continue
            val now = item.get("now")?.takeIf { !it.isJsonNull }?.asString
            val nodes = ArrayList<String>()
            val all = item.getAsJsonArray("all")
            if (all != null) {
                for (node in all) {
                    if (!node.isJsonNull) nodes.add(node.asString)
                }
            }
            result.add(ProxyGroup(name, type, now, nodes))
        }
        return result
    }

    fun select(group: String, node: String): Boolean {
        return try {
            val url = "$base/proxies".toHttpUrl().newBuilder()
                .addPathSegment(group)
                .build()
            val body = "{\"name\":\"${escape(node)}\"}".toRequestBody(JSON)
            val request = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $secret")
                .put(body)
                .build()
            client.newCall(request).execute().use { it.isSuccessful }
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * 热重载配置：内核进程不退出，mixed 端口和 secret 都不变，只重新读一遍配置。
     * 改直连域名、开关国内直连、换订阅这类操作走这里，比整核重启少一次断流。
     *
     * 注意不能带 force=true：内核里 force 会走 listener.ReCreateMixed()，
     * 把 mixed 监听关掉重建，现有连接全断。不带 force 时只更新代理/规则/DNS，
     * 监听器原样保留（见 hub/executor/executor.go 的 updateListeners）。
     */
    fun reload(configPath: File): Boolean {
        return try {
            val url = "$base/configs".toHttpUrl()
            val body = "{\"path\":\"${escape(configPath.absolutePath)}\"}".toRequestBody(JSON)
            val request = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $secret")
                .put(body)
                .build()
            client.newCall(request).execute().use { it.isSuccessful }
        } catch (th: Throwable) {
            AppLog.d("EngineApi", "reload failed: ${th.message}")
            false
        }
    }

    /**
     * 节点延迟。探测点要能从国内和国外出口都访问到：只用 gstatic 时，
     * 国内出口（或直连节点）一律超时，看起来像节点全坏了。
     */
    fun delay(node: String, timeoutMs: Int = 5000): Int? {
        for (target in delayTargets) {
            val value = delayOnce(node, target, timeoutMs)
            if (value != null) return value
        }
        return null
    }

    private fun delayOnce(node: String, target: String, timeoutMs: Int): Int? {
        return try {
            val url = "$base/proxies".toHttpUrl().newBuilder()
                .addPathSegment(node)
                .addPathSegment("delay")
                .addQueryParameter("timeout", timeoutMs.toString())
                .addQueryParameter("url", target)
                .build()
            val request = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $secret")
                .get()
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val text = response.body?.string() ?: return null
                val root = JsonParser.parseString(text).asJsonObject
                root.get("delay")?.takeIf { !it.isJsonNull }?.asInt
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun get(url: String): JsonObject? {
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $secret")
            .get()
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val text = response.body?.string() ?: return null
            return JsonParser.parseString(text).asJsonObject
        }
    }

    private fun isGroupType(type: String): Boolean {
        return type.equals("Selector", true) ||
            type.equals("URLTest", true) ||
            type.equals("Fallback", true) ||
            type.equals("LoadBalance", true) ||
            type.equals("Relay", true)
    }

    private fun escape(value: String): String {
        return value.replace("\\", "\\\\").replace("\"", "\\\"")
    }

    private companion object {
        val JSON = "application/json; charset=utf-8".toMediaType()

        /** 先试海外（gstatic，国外出口正常时最准），再试国内（小米 204，国内出口不会被墙）。 */
        val delayTargets = listOf(
            "http://www.gstatic.com/generate_204",
            "http://connect.rom.miui.com/generate_204",
        )
    }
}
