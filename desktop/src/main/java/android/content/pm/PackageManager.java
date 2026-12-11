package android.content.pm;

import java.util.ArrayList;
import java.util.List;

/** 动态 jar 只用到包名 / 图标标签 / 签名等轻量信息，这里返回安全的空实现。 */
public class PackageManager {
    public static final int PERMISSION_GRANTED = 0;
    public static final int PERMISSION_DENIED = -1;
    public static final int GET_SIGNATURES = 64;
    public static final int GET_META_DATA = 128;

    public static final String FEATURE_WIFI = "android.hardware.wifi";
    public static final String FEATURE_BLUETOOTH = "android.hardware.bluetooth";

    public ApplicationInfo getApplicationInfo(String packageName, int flags) {
        return new ApplicationInfo(packageName);
    }

    public CharSequence getApplicationLabel(ApplicationInfo info) {
        return info == null ? "AVBox" : info.loadLabel(this);
    }

    public PackageInfo getPackageInfo(String packageName, int flags) {
        return new PackageInfo(packageName);
    }

    public int checkPermission(String permName, String pkgName) {
        return PERMISSION_GRANTED;
    }

    public List<ApplicationInfo> getInstalledApplications(int flags) {
        return new ArrayList<>();
    }

    /** 桌面端没有硬件特性概念：一律「有」，避免 jar 走降级分支。 */
    public boolean hasSystemFeature(String name) {
        return true;
    }

    /** 桌面端不启动外部 App，返回 null 让调用方走「未安装」分支。 */
    public android.content.Intent getLaunchIntentForPackage(String packageName) {
        return null;
    }

    public ProviderInfo resolveContentProvider(String name, int flags) {
        return null;
    }

    public List<ProviderInfo> queryContentProviders(String processName, int uid, int flags) {
        return new ArrayList<>();
    }

    /** `getPackageInfo`/`getApplicationInfo` 的受检异常，jar 里会 catch。 */
    public static class NameNotFoundException extends Exception {
        public NameNotFoundException() {
            super();
        }

        public NameNotFoundException(String name) {
            super(name);
        }
    }
}
