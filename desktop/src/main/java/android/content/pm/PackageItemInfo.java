package android.content.pm;

/** PackageItemInfo 桩：`loadLabel`/`loadIcon` 在桌面端没有资源可读，返回安全值。 */
public class PackageItemInfo {
    public String name;
    public String packageName = "com.github.avbox.desktop";
    public int labelRes;
    public CharSequence nonLocalizedLabel;
    public int icon;

    public CharSequence loadLabel(PackageManager pm) {
        if (nonLocalizedLabel != null) return nonLocalizedLabel;
        return name == null ? "AVBox" : name;
    }

    public android.graphics.drawable.Drawable loadIcon(PackageManager pm) {
        return null;
    }
}
