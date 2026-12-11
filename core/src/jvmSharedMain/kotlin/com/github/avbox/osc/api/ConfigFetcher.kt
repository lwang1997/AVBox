package com.github.avbox.osc.api

import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * 拉取配置文本（sites.json / live 源 / 采集仓）。
 *
 * 桌面端与 Android 端共用同一份「怎么请求」的约定：`okhttp/3.15` 这个 UA 是 TVBox 系
 * 配置服务器普遍白名单的写法，app 侧（`SpiderLoader`、`FileUtils`）用的也是它。
 */
object ConfigFetcher {

    const val DEFAULT_UA = "okhttp/3.15"

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(40, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    /**
     * 取回 [url] 的文本内容（UTF-8）。
     *
     * @param userAgent 覆盖默认 UA（直播源里常自带 ua）
     * @param headers 额外请求头（referer / 自定义 header 等），不允许发送的头请先经 HeaderGuard 过滤
     * @throws IOException 非 2xx、网络不可达、响应体为空。
     */
    @JvmStatic
    @JvmOverloads
    fun fetchText(
        url: String,
        userAgent: String = DEFAULT_UA,
        headers: Map<String, String> = emptyMap(),
    ): String {
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .header("Accept", "application/json,text/plain,*/*")
        for ((key, value) in headers) {
            if (key.isBlank() || value.isBlank()) continue
            if (key.equals("User-Agent", true) || key.equals("Accept", true)) continue
            runCatching { builder.header(key, value) }
        }
        val request = builder.build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP " + response.code + " " + response.message)
            val body = response.body ?: throw IOException("空响应体")
            val text = body.string()
            if (text.isEmpty()) throw IOException("响应体为空字符串")
            return text
        }
    }
}
