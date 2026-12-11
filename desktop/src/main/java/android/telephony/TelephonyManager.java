package android.telephony;

/**
 * TelephonyManager 桩。
 *
 * 动态 jar 用它的唯一目的是拼设备指纹；桌面端没有蜂窝信息，返回稳定的伪值，
 * 保证站点把我们当成「同一台设备」（每次启动换 ID 会触发风控）。
 */
public class TelephonyManager {

    public static final int NETWORK_TYPE_UNKNOWN = 0;
    public static final int NETWORK_TYPE_WIFI = 1;
    public static final int NETWORK_TYPE_LTE = 13;
    public static final int NETWORK_TYPE_NR = 20;

    public String getDeviceId() {
        return "000000000000000";
    }

    public String getImei() {
        return getDeviceId();
    }

    public String getMeid() {
        return getDeviceId();
    }

    public String getSubscriberId() {
        return "000000000000000";
    }

    public String getSimSerialNumber() {
        return "89860000000000000000";
    }

    public String getLine1Number() {
        return "";
    }

    public String getSimOperator() {
        return "46000";
    }

    public String getSimOperatorName() {
        return "CHINA MOBILE";
    }

    public String getNetworkOperator() {
        return "46000";
    }

    public String getNetworkOperatorName() {
        return "CHINA MOBILE";
    }

    public String getSimCountryIso() {
        return "cn";
    }

    public String getNetworkCountryIso() {
        return "cn";
    }

    public int getNetworkType() {
        return NETWORK_TYPE_WIFI;
    }

    public int getPhoneType() {
        return 1;
    }

    public int getSimState() {
        return 5;
    }
}
