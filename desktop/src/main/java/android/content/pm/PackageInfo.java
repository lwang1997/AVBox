package android.content.pm;

public class PackageInfo {
    public String packageName = "com.github.avbox.desktop";
    public String versionName = "1.0";
    public long versionCode = 1L;
    public int versionCodeMajor = 0;
    public Signature[] signatures = new Signature[0];
    public long firstInstallTime = 0L;
    public long lastUpdateTime = 0L;

    public PackageInfo() {
    }

    public PackageInfo(String packageName) {
        this.packageName = packageName;
    }

    public long getLongVersionCode() {
        return (versionCodeMajor << 32) | versionCode;
    }
}
