package com.github.avbox.osc.util

import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.request.crossfade
import java.io.File
import java.util.concurrent.TimeUnit
import okhttp3.Cache
import okhttp3.Interceptor
import okhttp3.OkHttpClient

object VodImages {

    private const val PIC_HTTP_CACHE_MB = 250L
    @Volatile
    private var picCacheDir: File? = null

    fun init() {
        SingletonImageLoader.setSafe { appContext ->
            ImageLoader.Builder(appContext)
                .components {
                    add(com.github.avbox.osc.util.CoilBridge.okhttpFetcher { picClient() })
                }
                .crossfade(true)
                .build()
        }
    }

    private fun picCache(): File? {
        picCacheDir?.let { return it }
        val dir = File(requireNotNull(AppContextHolder.context()) { "app context not initialized" }.cacheDir, "pic_http_cache")
        picCacheDir = dir
        return dir
    }

    private fun picClient(): OkHttpClient = OkHttpClient.Builder()
        .apply { ImageDns.provider?.invoke()?.let { dns(it) } }
        .proxySelector(com.github.avbox.osc.net.HttpClients.proxySelector())
        .proxyAuthenticator(com.github.avbox.osc.net.HttpClients.proxyAuthenticator())
        .cache(picCache()?.let { Cache(it, PIC_HTTP_CACHE_MB * 1024L * 1024L) })
        // 海报 URL 里的 @Referer/@Cookie/@Headers 尾巴统一由 :core 的 VodPicHeaders 剥离并转成请求头，
        // 桌面端的 ImageLoader 也挂同一个拦截器，两端不会各写一份。
        .addInterceptor(VodPicHeaders.interceptor)
        .addNetworkInterceptor(picForceCacheInterceptor)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    private val picForceCacheInterceptor = Interceptor { chain ->
        val response = chain.proceed(chain.request())
        val cc = response.header("Cache-Control")
        if (cc != null && (cc.contains("no-store") || cc.contains("no-cache") || cc.contains("max-age=0"))) {
            response.newBuilder()
                .removeHeader("Cache-Control")
                .removeHeader("Pragma")
                .header("Cache-Control", "public, max-age=604800")
                .build()
        } else {
            response
        }
    }

    // 纯字符串处理，实现在 :core 的 VodPicUrls（:ui 也要用）
    fun largePosterUrl(raw: String?): String? = VodPicUrls.largePosterUrl(raw)
}
