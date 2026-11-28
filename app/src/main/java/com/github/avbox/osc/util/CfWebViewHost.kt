package com.github.avbox.osc.util

import android.graphics.Bitmap
import android.net.Uri
import android.os.Message
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.annotation.Keep

/**
 * 给 Chaquopy 爬虫的 CF 验证弹窗补上 WebViewClient / WebChromeClient。
 *
 * Python 的 java.dynamic_proxy 只能代理接口（Chaquopy 文档：All arguments must be Java
 * interface types），而这两个都是类，所以只能在 Kotlin 侧落地，由插件通过 jclass 调用；
 * 类不存在时插件会退化为原来的裸 WebView 行为。
 */
@Keep
object CfWebViewHost {

    @JvmStatic
    fun configure(webView: WebView) {
        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                blockNonHttp(request.url?.scheme.orEmpty(), request.url?.toString().orEmpty())

            @Suppress("DEPRECATION")
            override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean =
                blockNonHttp(Uri.parse(url).scheme.orEmpty(), url)
        }
        webView.webChromeClient = object : WebChromeClient() {
            override fun onCreateWindow(
                view: WebView,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: Message,
            ): Boolean {
                return try {
                    val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
                    val popup = WebView(view.context).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        webViewClient = PopupForwarder(view)
                    }
                    transport.webView = popup
                    resultMsg.sendToTarget()
                    AppLog.i("echo-cfweb pyOnCreateWindow isDialog=$isDialog userGesture=$isUserGesture")
                    true
                } catch (th: Throwable) {
                    AppLog.e("CfWebViewHost", th)
                    false
                }
            }
        }
    }

    /** 非 http(s) 导航返回 true 表示留在本 WebView，避免被系统浏览器接管 */
    private fun blockNonHttp(scheme: String, url: String): Boolean {
        val external = scheme != "http" && scheme != "https"
        if (external) AppLog.i("echo-cfweb pyBlockNonHttp url=${url.take(160)} scheme=$scheme")
        return external
    }

    /** 验证页走 window.open 时，把 popup 的 http(s) 地址回灌到主 WebView */
    private class PopupForwarder(private val main: WebView) : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
            forward(request.url?.toString().orEmpty())

        @Suppress("DEPRECATION")
        override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean = forward(url)

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            forward(url)
        }

        private fun forward(url: String): Boolean {
            if (url.startsWith("http://") || url.startsWith("https://")) {
                AppLog.i("echo-cfweb pyPopupForward url=${url.take(160)}")
                try {
                    main.loadUrl(url)
                } catch (ignored: Throwable) {
                }
            }
            return true
        }
    }
}
