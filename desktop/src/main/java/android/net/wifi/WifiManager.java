package android.net.wifi;

/**
 * 动态 jar 的 WifiManager 桩：部分爬虫用 `getSystemService("wifi")` 取本机 IP
 * （`getConnectionInfo().getIpAddress()`），桌面端没有 Android WiFi 服务，
 * 用 [WifiInfo] 的网卡枚举兜底即可满足调用，不再抛 NoClassDefFoundError。
 *
 * `getConnectionInfo()` 返回顶层类 `android.net.wifi.WifiInfo`，与爬虫字节码签名一致。
 */
public final class WifiManager {

    public static final int ACTION_WIFI_SCAN = 0;

    private final WifiInfo info = new WifiInfo();

    public WifiInfo getConnectionInfo() {
        return info;
    }

    public boolean isWifiEnabled() {
        return true;
    }
}
