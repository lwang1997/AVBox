package com.fongmi.android.tv.ui.activity

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import com.github.avbox.osc.ui.WindowSize
import com.github.avbox.osc.util.ActivityStack
import com.github.avbox.osc.util.AppContextHolder
import com.github.avbox.osc.util.AppLog

/**
 * 爬虫登录页：官方契约 `WebActivity.open(web_url, cookie_name)`。
 * 打开指定地址，轮询 CookieManager；目标 Cookie 从旧值变为新值后自动关窗。
 */
class WebActivity : AppCompatActivity() {

    private var webView: WebView? = null
    private var webUrl: String = ""
    private var cookieName: String = ""
    private var initialCookie: String = ""
    private var finished = false

    private val handler = Handler(Looper.getMainLooper())

    private val cookieWatcher = object : Runnable {
        override fun run() {
            if (finished) return
            if (cookieChanged()) {
                CookieManager.getInstance().flush()
                AppLog.i("echo-web login cookie updated, close")
                finish()
                return
            }
            handler.postDelayed(this, COOKIE_POLL_MS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // 不继承 BaseActivity，这里单独补同样的方向策略：手机布局锁竖屏、大屏放开，
        // 且必须在建窗之前设置，避免爬虫登录页先横屏再转竖屏。
        requestedOrientation =
            if (WindowSize.shouldLockPortrait(resources.configuration.smallestScreenWidthDp)) {
                ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            } else {
                ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        super.onCreate(savedInstanceState)
        webUrl = intent.getStringExtra(EXTRA_WEB_URL).orEmpty()
        cookieName = intent.getStringExtra(EXTRA_COOKIE_NAME).orEmpty()
        if (webUrl.isEmpty()) {
            finish()
            return
        }
        CookieManager.getInstance().setAcceptCookie(true)
        initialCookie = cookieValue(CookieManager.getInstance().getCookie(webUrl), cookieName)
        val view = createWebView()
        webView = view
        setContentView(view)
        view.loadUrl(webUrl)
        handler.postDelayed(cookieWatcher, COOKIE_POLL_MS)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val web = webView
                if (web != null && web.canGoBack()) {
                    web.goBack()
                } else {
                    finish()
                }
            }
        })
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createWebView(): WebView {
        val view = WebView(this)
        view.layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
        val settings = view.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.databaseEnabled = true
        settings.cacheMode = WebSettings.LOAD_DEFAULT
        settings.userAgentString = getUserAgent()
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
        CookieManager.getInstance().setAcceptThirdPartyCookies(view, true)
        view.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                if (cookieChanged()) {
                    CookieManager.getInstance().flush()
                    finish()
                }
            }
        }
        view.webChromeClient = WebChromeClient()
        return view
    }

    private fun cookieChanged(): Boolean {
        if (cookieName.isEmpty()) return false
        val current = cookieValue(CookieManager.getInstance().getCookie(webUrl), cookieName)
        return current.isNotEmpty() && current != initialCookie
    }

    override fun onDestroy() {
        finished = true
        handler.removeCallbacks(cookieWatcher)
        webView?.let {
            it.stopLoading()
            it.destroy()
        }
        webView = null
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_WEB_URL = "web_url"
        private const val EXTRA_COOKIE_NAME = "cookie_name"
        private const val COOKIE_POLL_MS = 500L

        @JvmStatic
        fun open(webUrl: String?, cookieName: String?) {
            val url = webUrl.orEmpty()
            if (url.isEmpty()) return
            Handler(Looper.getMainLooper()).post {
                val context = currentContext() ?: return@post
                val intent = Intent(context, WebActivity::class.java).apply {
                    putExtra(EXTRA_WEB_URL, url)
                    putExtra(EXTRA_COOKIE_NAME, cookieName.orEmpty())
                    if (context !is android.app.Activity) {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                }
                context.startActivity(intent)
            }
        }

        @JvmStatic
        fun open(webUrl: String?) {
            open(webUrl, "")
        }

        @JvmStatic
        fun getUserAgent(): String {
            return try {
                val context = AppContextHolder.context()
                if (context == null) "" else WebSettings.getDefaultUserAgent(context)
            } catch (th: Throwable) {
                AppLog.e("WebActivity", th)
                ""
            }
        }

        private fun currentContext(): Context? {
            val stack = ActivityStack.getInstance()
            if (stack.isActivity()) {
                return try {
                    stack.currentActivity()
                } catch (th: Throwable) {
                    AppContextHolder.context()
                }
            }
            return AppContextHolder.context()
        }

        private fun cookieValue(cookie: String?, name: String): String {
            if (cookie.isNullOrEmpty() || name.isEmpty()) return ""
            for (part in cookie.split(';')) {
                val index = part.indexOf('=')
                if (index <= 0) continue
                if (part.substring(0, index).trim() == name) {
                    return part.substring(index + 1).trim()
                }
            }
            return ""
        }
    }
}
