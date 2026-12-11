package android.net.wifi;

import java.net.NetworkInterface;

/** 桌面端 WifiInfo 桩：IP 用 Java 网卡枚举替代，避免动态 jar 的 NoClassDefFoundError。 */
public class WifiInfo {

    public int getIpAddress() {
        try {
            var it = NetworkInterface.getNetworkInterfaces();
            while (it.hasMoreElements()) {
                var nif = it.nextElement();
                var addrs = nif.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    var addr = addrs.nextElement();
                    byte[] b = addr.getAddress();
                    if (b.length == 4 && !addr.isLoopbackAddress()) {
                        return ((b[0] & 0xFF) << 24) | ((b[1] & 0xFF) << 16) |
                               ((b[2] & 0xFF) << 8) | (b[3] & 0xFF);
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return 0;
    }

    public String getMacAddress() {
        return "00:00:00:00:00:00";
    }

    public String getSSID() {
        return "";
    }
}
