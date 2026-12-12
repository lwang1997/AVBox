package android.webkit;

/** WebViewClient 桩：`merge/C0/j/k` 只用来 `setWebViewClient(new g())` 挂导航回调。 */
public class WebViewClient {

    public boolean shouldOverrideUrlLoading(WebView view, String url) {
        return false;
    }

    public void onPageFinished(WebView view, String url) {
    }
}
