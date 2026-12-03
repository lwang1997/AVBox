package com.github.avbox.osc.proxy

import com.github.avbox.osc.util.AppLog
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

// T1：ProxyController 在 :app 侧跨模块使用（含返回类型字段）→ public
data class SubscriptionFetch(
    val text: String,
    val userInfo: SubscriptionUserInfo?,
)

/**
 * 订阅/链接拉取：独立 OkHttpClient（系统信任链，不用 App 里那套 trust-all），
 * 代理开启时经本地 mixed 端口，关闭时直连。
 */
object SubscriptionFetcher {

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

    /**
     * 代理走不通时的兜底：订阅域名通常自己就能访问，直连往往比坏节点更容易成功。
     * 否则会死锁——节点全挂时想更新订阅，而更新订阅又要经过节点。
     */
    private val directClient: OkHttpClient by lazy {
        client.newBuilder().proxy(Proxy.NO_PROXY).build()
    }

    private class HttpStatusException(val code: Int) : IOException("HTTP $code")

    /**
     * [callTimeoutMs] 覆盖默认的 70s 总超时。订阅列表（provider）预取要用短超时：
     * 一个 provider 卡住不该让整个内核启动停在 Starting。
     */
    suspend fun fetch(url: String, callTimeoutMs: Long? = null): SubscriptionFetch = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "*/*")
            .build()
        try {
            execute(client, request, callTimeoutMs)
        } catch (th: HttpStatusException) {
            // 4xx 是订阅本身的问题，换直连也没用；5xx 常见于代理转发失败，值得重试一次。
            if (th.code < 500 || !ProxyRuntime.isRouting) throw th
            AppLog.d("SubscriptionFetcher", "proxy returned ${th.code}, retry direct")
            execute(directClient, request, callTimeoutMs)
        } catch (th: IOException) {
            if (!ProxyRuntime.isRouting) throw th
            AppLog.d("SubscriptionFetcher", "proxy fetch failed, retry direct")
            execute(directClient, request, callTimeoutMs)
        }
    }

    private fun execute(target: OkHttpClient, request: Request, callTimeoutMs: Long?): SubscriptionFetch {
        val call = target.newCall(request)
        if (callTimeoutMs != null) call.timeout().timeout(callTimeoutMs, TimeUnit.MILLISECONDS)
        call.execute().use { response ->
            if (!response.isSuccessful) throw HttpStatusException(response.code)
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
            return SubscriptionFetch(text, parseUserInfo(response.header("subscription-userinfo")))
        }
    }

    suspend fun fetchText(url: String, callTimeoutMs: Long? = null): String = fetch(url, callTimeoutMs).text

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
