package android.webkit;

import android.content.Context;
import android.view.UiBridge;
import android.view.ViewGroup;

import com.github.avbox.osc.util.AppLog;

/**
 * WebView 桩：桌面端没有浏览器内核，这里只保留「登录页地址」这一份状态。
 *
 * `merge/C0/j/k`（内置网页浏览器登录）的流程是：
 * `new WebView(ctx)` → `loadUrl(登录页)` → 用户登录 → 点「确定」时用
 * `CookieManager.getCookie(url)` + `getSettings().getUserAgentString()` 拼成凭证交给 spider。
 *
 * 桌面实现：Compose 侧（AndroidDialogHost 的 WebViewNode）把这个地址画成
 * 「用系统浏览器打开 + 粘贴 Cookie」的面板，写回 {@link CookieManager}，
 * 于是 jar 的「确定」拿到的 Cookie 就是用户在浏览器里登录后的那一份。
 * 不静默失败：面板本身说明了要做什么，加载地址也会进日志。
 */
public class WebView extends ViewGroup {

    private final WebSettings settings = new WebSettings();
    private String url = "";
    private String loginCookieText = "";

    public WebView(Context context) {
        super(context);
    }

    public WebSettings getSettings() {
        return settings;
    }

    public void setWebChromeClient(WebChromeClient client) {
    }

    public void setWebViewClient(WebViewClient client) {
    }

    public void loadUrl(String url) {
        this.url = url == null ? "" : url;
        AppLog.i("desktop WebView login page: " + this.url);
        UiBridge.invalidate();
    }

    public String getUrl() {
        return url;
    }

    /** 渲染器读：用户在桌面面板里填的 Cookie 原文（供重画时不丢）。 */
    public String getLoginCookieText() {
        return loginCookieText;
    }

    public void setLoginCookieText(String text) {
        this.loginCookieText = text == null ? "" : text;
    }

    public void setScrollBarStyle(int style) {
    }

    public void stopLoading() {
    }

    public void reload() {
    }

    public void clearHistory() {
    }

    public void clearCache(boolean includeDiskFiles) {
    }

    public void onPause() {
    }

    public void onResume() {
    }

    public void destroy() {
    }
}
