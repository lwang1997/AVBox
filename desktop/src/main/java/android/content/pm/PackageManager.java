package android.content.pm;

import java.util.ArrayList;
import java.util.List;

/** 动态 jar 只用到包名 / 图标标签 / 签名等轻量信息，这里返回安全的空实现。 */
public class PackageManager {
    public static final int PERMISSION_GRANTED = 0;
    public static final int PERMISSION_DENIED = -1;
    public static final int GET_SIGNATURES = 64;

    public ApplicationInfo getApplicationInfo(String packageName, int flags) {
        return new ApplicationInfo(packageName);
    }

    public CharSequence getApplicationLabel(ApplicationInfo info) {
        return "AVBox";
    }

    public PackageInfo getPackageInfo(String packageName, int flags) {
        return new PackageInfo();
    }

    public int checkPermission(String permName, String pkgName) {
        return PERMISSION_GRANTED;
    }

    public List<ApplicationInfo> getInstalledApplications(int flags) {
        return new ArrayList<>();
    }
}
