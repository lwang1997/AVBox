package com.github.avbox.osc.proxy

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.Proxy
import java.util.concurrent.TimeUnit

/**
 * 本地 mihomo 的外部控制器 API（只监听 127.0.0.1）。
 */
internal class EngineApi(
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
            if (name == "GLOBAL") continue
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

    fun delay(node: String, timeoutMs: Int = 5000): Int? {
        return try {
            val url = "$base/proxies".toHttpUrl().newBuilder()
                .addPathSegment(node)
                .addPathSegment("delay")
                .addQueryParameter("timeout", timeoutMs.toString())
                .addQueryParameter("url", "http://www.gstatic.com/generate_204")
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
    }
}
