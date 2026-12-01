package com.github.avbox.osc.proxy

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.util.concurrent.TimeUnit

internal data class SubscriptionFetch(
    val text: String,
    val userInfo: SubscriptionUserInfo?,
)

/**
 * 订阅/链接拉取：独立 OkHttpClient（系统信任链，不用 App 里那套 trust-all），
 * 代理开启时经本地 mixed 端口，关闭时直连。
 */
internal object SubscriptionFetcher {

    private const val MAX_BYTES = 12 * 1024 * 1024
    private const val USER_AGENT = "mihomo/1.19.34"

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .proxySelector(RuntimeProxySelector)
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .callTimeout(70, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    suspend fun fetch(url: String): SubscriptionFetch = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "*/*")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("HTTP ${response.code}")
            }
            val body = response.body ?: throw IOException("empty body")
            val source = body.byteStream()
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            var total = 0
            while (true) {
                val read = source.read(buffer)
                if (read <= 0) break
                total += read
                if (total > MAX_BYTES) throw IOException("subscription too large")
                output.write(buffer, 0, read)
            }
            val text = output.toString(Charsets.UTF_8.name())
            SubscriptionFetch(text, parseUserInfo(response.header("subscription-userinfo")))
        }
    }

    suspend fun fetchText(url: String): String = fetch(url).text

    private fun parseUserInfo(header: String?): SubscriptionUserInfo? {
        if (header.isNullOrBlank()) return null
        var upload = 0L
        var download = 0L
        var total = 0L
        var expire = 0L
        var found = false
        for (part in header.split(';', ',')) {
            val idx = part.indexOf('=')
            if (idx <= 0) continue
            val key = part.substring(0, idx).trim().lowercase()
            val value = part.substring(idx + 1).trim().toLongOrNull() ?: continue
            when (key) {
                "upload" -> upload = value
                "download" -> download = value
                "total" -> total = value
                "expire" -> expire = value
                else -> continue
            }
            found = true
        }
        return if (found) SubscriptionUserInfo(upload, download, total, expire) else null
    }

    private object RuntimeProxySelector : ProxySelector() {
        override fun select(uri: URI?): List<Proxy> {
            val proxy = ProxyRuntime.proxyForHost(uri?.host)
            return if (proxy != null) listOf(proxy) else listOf(Proxy.NO_PROXY)
        }

        override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: java.io.IOException?) {
            // no-op
        }
    }
}
