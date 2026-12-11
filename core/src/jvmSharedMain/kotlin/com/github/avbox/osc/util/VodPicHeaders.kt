package com.github.avbox.osc.util

import com.google.gson.Gson
import com.google.gson.JsonObject
import okhttp3.Interceptor
import okhttp3.Request
import java.net.URLDecoder

/**
 * 影片海报 URL 的「内嵌请求头」解析。
 *
 * 站点常把防盗链需要的东西直接塞在 `vod_pic` 里，形如：
 * ```
 * https://img.example.com/a.jpg@Referer=https://www.example.com@User-Agent=Mozilla/5.0
 * https://img.example.com/b.jpg@Headers=%7B%22Referer%22%3A%22...%22%7D
 * ```
 * 直接拿整串去请求必然 404 —— 必须先剥掉 `@...` 尾巴，把 `@Headers` / `@Cookie` /
 * `@User-Agent` / `@Referer` 转成真正的请求头。
 *
 * 这段逻辑原先写在 app 的 `VodImages` 里（只给 Android 的 Coil 用），抽到 `:core`
 * 是为了让桌面端的 ImageLoader 也能挂同一个 [interceptor]，两端行为一致。
 */
object VodPicHeaders {

    private const val TAG = "VodPicHeaders"

    /** 挂在 OkHttp 上的拦截器：命中带 `@` 的图片地址就改写成「干净 URL + 补齐请求头」。 */
    @JvmField
    val interceptor: Interceptor = Interceptor { chain ->
        val request = chain.request()
        val parsed = parse(request.url.toString())
        if (parsed == null) chain.proceed(request) else chain.proceed(rewrite(request, parsed.first, parsed.second))
    }

    /**
     * 解析原始地址，返回「干净 URL + 需要补的请求头」；不需要改写时返回 null。
     *
     * `data:` 内联图与不带 `@` 的普通地址一律返回 null。
     */
    @JvmStatic
    fun parse(raw: String): Pair<String, Map<String, String>>? {
        if (raw.startsWith("data:") || !raw.contains('@')) return null
        val url = raw.split("@")[0]
        if (url.isEmpty()) return null

        val headers = LinkedHashMap<String, String>()
        grab(raw, "@Headers")?.let { json ->
            try {
                val decoded = URLDecoder.decode(json, "UTF-8")
                val obj = Gson().fromJson(decoded, JsonObject::class.java)
                for (key in obj.keySet()) put(headers, key, obj.get(key)?.asString)
            } catch (ignored: Throwable) {
                // 解码失败不能整张图挂掉，退化成「只用显式的 @Referer/@Cookie」
                AppLog.d(TAG, "pic url @Headers decode failed, skip extra headers")
            }
        }
        put(headers, "Cookie", grab(raw, "@Cookie"))
        put(headers, "User-Agent", grab(raw, "@User-Agent"))
        put(headers, "Referer", grab(raw, "@Referer"))
        return url to headers
    }

    /** 按 [parse] 的结果改写请求：换 URL + 逐个 header 覆盖。 */
    @JvmStatic
    fun rewrite(request: Request, url: String, headers: Map<String, String>): Request {
        val builder = request.newBuilder().url(url)
        for ((key, value) in headers) builder.header(key, value)
        return builder.build()
    }

    private fun grab(raw: String, key: String): String? =
        if (raw.contains("$key=")) raw.split("$key=")[1].split("@")[0] else null

    private fun put(target: MutableMap<String, String>, key: String, value: String?) {
        if (key.isEmpty() || value.isNullOrEmpty()) return
        target[key] = value
    }
}
