package com.github.avbox.osc.proxy

import android.os.Handler
import android.os.Looper
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import com.github.avbox.osc.util.AppLog
import java.util.concurrent.Executor

/**
 * WebView 不吃 java.net.ProxySelector，只能走 androidx.webkit 的进程级代理覆盖。
 * 老版本 WebView 不支持时静默降级，OkHttp/播放仍然走代理。
 */
internal object ProxyWebView {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val mainExecutor = Executor { command -> mainHandler.post(command) }

    fun isSupported(): Boolean {
        return try {
            WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)
        } catch (_: Throwable) {
            false
        }
    }

    fun apply(port: Int) {
        if (port <= 0) return
        if (!isSupported()) {
            AppLog.i("ProxyWebView PROXY_OVERRIDE unsupported")
            return
        }
        mainHandler.post {
            try {
                val config = try {
                    ProxyConfig.Builder()
                        .addProxyRule("127.0.0.1:$port")
                        .addBypassRule("localhost")
                        .addBypassRule("127.0.0.1")
                        .build()
                } catch (_: Throwable) {
                    ProxyConfig.Builder().addProxyRule("127.0.0.1:$port").build()
                }
                ProxyController.getInstance().setProxyOverride(config, mainExecutor) {
                    AppLog.i("ProxyWebView proxy override applied")
                }
            } catch (th: Throwable) {
                AppLog.e("ProxyWebView", th)
            }
        }
    }

    fun clear() {
        if (!isSupported()) return
        mainHandler.post {
            try {
                ProxyController.getInstance().clearProxyOverride(mainExecutor) {
                    AppLog.i("ProxyWebView proxy override cleared")
                }
            } catch (th: Throwable) {
                AppLog.e("ProxyWebView", th)
            }
        }
    }
}
