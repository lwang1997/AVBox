package android.webkit;

import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * CookieManager 桩：进程内按域名保存 Cookie。
 *
 * 桌面端 jar 的 HTTP 请求走 jar 自带的 OkHttp，不会读这里；但很多 spider 是
 * 「先 CookieManager.setCookie 再自己发请求」，只要 set/get 自洽就不会崩。
 * 注意这里不能联动到 DesktopSourceClient 的 CookieJar —— 两套逻辑混在一起反而更难排查。
 *
 * **删除是延迟的**：Android 的 `removeAllCookie()` / `removeSessionCookie()` 是异步投递到
 * CookieMonster 线程的，`getCookie()` 却是同步读，所以 `merge/C0/j/k` 的登录流程
 * （先删除全部 Cookie，紧接着 `getCookie` 取刚登录的 Cookie）在手机上能工作靠的正是这个竞态。
 * 这里照抄同样的语义：删除挂起到 {@link #CLEAR_DELAY_MILLIS} 之后执行；挂起期间发生
 * `setCookie` 时先把删除落地再写入，保证「删除 → 写入」的先后顺序与手机一致。
 */
public class CookieManager {

    private static final CookieManager INSTANCE = new CookieManager();

    /** 模拟异步删除的落地延迟：只要比 jar 的「删除后立刻 get」间隔长即可。 */
    private static final long CLEAR_DELAY_MILLIS = 200L;

    private static final ScheduledExecutorService CLEARER = Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, "android-cookie-clear");
        thread.setDaemon(true);
        return thread;
    });

    private final Map<String, String> cookies = new LinkedHashMap<>();
    private boolean acceptCookie = true;
    private boolean pendingClear;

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
        applyPendingClear();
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
        queueClear();
        if (callback != null) callback.onReceiveValue(Boolean.TRUE);
    }

    public synchronized void removeSessionCookies(ValueCallback<Boolean> callback) {
        queueClear();
        if (callback != null) callback.onReceiveValue(Boolean.TRUE);
    }

    public synchronized void removeAllCookie() {
        queueClear();
    }

    public synchronized void removeSessionCookie() {
        queueClear();
    }

    /** 挂起一次「删除全部 Cookie」：到点再真正清空，期间的 get 仍能读到（与手机端竞态一致）。 */
    private void queueClear() {
        pendingClear = true;
        CLEARER.schedule(() -> {
            synchronized (CookieManager.this) {
                if (pendingClear) {
                    cookies.clear();
                    pendingClear = false;
                }
            }
        }, CLEAR_DELAY_MILLIS, TimeUnit.MILLISECONDS);
    }

    /** 写入前先把挂起的删除落地，保证「删除 → 写入」的顺序与 Android 一致。 */
    private void applyPendingClear() {
        if (!pendingClear) return;
        cookies.clear();
        pendingClear = false;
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
