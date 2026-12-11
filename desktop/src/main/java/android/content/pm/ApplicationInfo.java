package android.content.pm;

public class ApplicationInfo extends PackageItemInfo {
    public int targetSdkVersion = 34;
    public int minSdkVersion = 21;
    public int labelRes = 0;
    public int banner = 0;
    public int flags = 0;
    public CharSequence nonLocalizedLabel = null;

    public ApplicationInfo() {
    }

    public ApplicationInfo(String packageName) {
        this.packageName = packageName;
    }
}
