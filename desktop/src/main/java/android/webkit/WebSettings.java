package android.webkit;

/**
 * WebSettings 桩：只保存参数，不驱动任何渲染。
 *
 * 唯一有语义的是 UA：`merge/C0/j/k` 点「确定」时会把
 * `getSettings().getUserAgentString()` 与 Cookie 拼成 `UA#Cookie$$$验证码`
 * 存成登录凭证，所以这里必须给出一个手机 WebView 形状的默认值。
 */
public class WebSettings {

    public enum LayoutAlgorithm {
        NARROW_COLUMNS,
        SINGLE_COLUMN,
        NORMAL
    }

    public enum PluginState {
        OFF,
        ON,
        ON_DEMAND
    }

    public enum RenderPriority {
        LOW,
        NORMAL,
        HIGH
    }

    /** 与 Android WebView 默认 UA 同构：站点按移动端返回同一个登录页。 */
    private static final String DEFAULT_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 13; Pixel 7 Build/TQ3A.230805.001; wv) "
                    + "AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 "
                    + "Chrome/120.0.6099.144 Mobile Safari/537.36";

    private String userAgentString = DEFAULT_USER_AGENT;
    private boolean javaScriptEnabled;
    private boolean blockNetworkImage;
    private boolean allowContentAccess;
    private boolean appCacheEnabled;
    private boolean builtInZoomControls;
    private boolean loadWithOverviewMode;
    private boolean supportZoom;
    private boolean useWideViewPort;
    private boolean javaScriptCanOpenWindowsAutomatically;
    private int mixedContentMode;
    private int textZoom = 100;
    private LayoutAlgorithm layoutAlgorithm = LayoutAlgorithm.NORMAL;
    private PluginState pluginState = PluginState.OFF;
    private RenderPriority renderPriority = RenderPriority.NORMAL;

    public String getUserAgentString() {
        return userAgentString;
    }

    public void setUserAgentString(String userAgent) {
        if (userAgent != null && !userAgent.isEmpty()) this.userAgentString = userAgent;
    }

    public void setJavaScriptEnabled(boolean flag) {
        this.javaScriptEnabled = flag;
    }

    public boolean getJavaScriptEnabled() {
        return javaScriptEnabled;
    }

    public void setBlockNetworkImage(boolean flag) {
        this.blockNetworkImage = flag;
    }

    public void setAllowContentAccess(boolean flag) {
        this.allowContentAccess = flag;
    }

    public void setAppCacheEnabled(boolean flag) {
        this.appCacheEnabled = flag;
    }

    public void setBuiltInZoomControls(boolean flag) {
        this.builtInZoomControls = flag;
    }

    public void setLoadWithOverviewMode(boolean flag) {
        this.loadWithOverviewMode = flag;
    }

    public void setSupportZoom(boolean flag) {
        this.supportZoom = flag;
    }

    public void setUseWideViewPort(boolean flag) {
        this.useWideViewPort = flag;
    }

    public void setJavaScriptCanOpenWindowsAutomatically(boolean flag) {
        this.javaScriptCanOpenWindowsAutomatically = flag;
    }

    public void setMixedContentMode(int mode) {
        this.mixedContentMode = mode;
    }

    public void setTextZoom(int textZoom) {
        this.textZoom = textZoom;
    }

    public void setLayoutAlgorithm(LayoutAlgorithm algorithm) {
        if (algorithm != null) this.layoutAlgorithm = algorithm;
    }

    public void setPluginState(PluginState state) {
        if (state != null) this.pluginState = state;
    }

    public void setRenderPriority(RenderPriority priority) {
        if (priority != null) this.renderPriority = priority;
    }
}
