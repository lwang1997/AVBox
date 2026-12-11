package android.webkit;

import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * CookieManager 桩：进程内按域名保存 Cookie。
 *
 * 桌面端 jar 的 HTTP 请求走 jar 自带的 OkHttp，不会读这里；但很多 spider 是
 * 「先 CookieManager.setCookie 再自己发请求」，只要 set/get 自洽就不会崩。
 * 注意这里不能联动到 DesktopSourceClient 的 CookieJar —— 两套逻辑混在一起反而更难排查。
 */
public class CookieManager {

    private static final CookieManager INSTANCE = new CookieManager();

    private final Map<String, String> cookies = new LinkedHashMap<>();
    private boolean acceptCookie = true;

    public static CookieManager getInstance() {
        return INSTANCE;
    }

    public void setAcceptCookie(boolean accept) {
        this.acceptCookie = accept;
    }

    public boolean acceptCookie() {
        return acceptCookie;
    }

    public synchronized void setCookie(String url, String value) {
        if (url == null || value == null) return;
        String host = hostOf(url);
        Map<String, String> jar = split(cookies.get(host));
        int eq = value.indexOf('=');
        String name = eq > 0 ? value.substring(0, eq).trim() : value.trim();
        String pair = eq > 0 ? value.substring(0, value.indexOf(';') > 0 ? value.indexOf(';') : value.length()).trim() : value;
        jar.put(name.toLowerCase(), pair);
        cookies.put(host, join(jar));
    }

    public void setCookie(String url, String value, ValueCallback<Boolean> callback) {
        setCookie(url, value);
        if (callback != null) callback.onReceiveValue(Boolean.TRUE);
    }

    public synchronized String getCookie(String url) {
        if (url == null) return null;
        String host = hostOf(url);
        StringBuilder sb = new StringBuilder();
        // 从最长匹配的域开始合并（父域 Cookie 对子域可见）
        List<String> keys = new ArrayList<>(new TreeMap<>(cookies).keySet());
        for (String key : keys) {
            if (host.equals(key) || host.endsWith("." + key)) {
                String value = cookies.get(key);
                if (value == null || value.isEmpty()) continue;
                if (sb.length() > 0) sb.append("; ");
                sb.append(value);
            }
        }
        return sb.length() == 0 ? null : sb.toString();
    }

    public synchronized void removeAllCookies(ValueCallback<Boolean> callback) {
        cookies.clear();
        if (callback != null) callback.onReceiveValue(Boolean.TRUE);
    }

    public synchronized void removeSessionCookies(ValueCallback<Boolean> callback) {
        if (callback != null) callback.onReceiveValue(Boolean.TRUE);
    }

    public synchronized void removeAllCookie() {
        cookies.clear();
    }

    public synchronized void removeSessionCookie() {
    }

    public void flush() {
    }

    public void setAcceptThirdPartyCookies(Object webview, boolean accept) {
    }

    private static String hostOf(String url) {
        try {
            String host = URI.create(url).getHost();
            return host == null ? url : host.toLowerCase();
        } catch (Exception e) {
            return url.toLowerCase();
        }
    }

    private static Map<String, String> split(String raw) {
        Map<String, String> jar = new LinkedHashMap<>();
        if (raw == null || raw.isEmpty()) return jar;
        for (String part : raw.split(";")) {
            String p = part.trim();
            if (p.isEmpty()) continue;
            int eq = p.indexOf('=');
            jar.put((eq > 0 ? p.substring(0, eq) : p).trim().toLowerCase(), p);
        }
        return jar;
    }

    private static String join(Map<String, String> jar) {
        StringBuilder sb = new StringBuilder();
        for (String v : jar.values()) {
            if (sb.length() > 0) sb.append("; ");
            sb.append(v);
        }
        return sb.toString();
    }
}
