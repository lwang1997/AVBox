package android.content.pm;

import android.content.res.XmlResourceParser;

/** PackageItemInfo 桩：`loadLabel`/`loadIcon`/`loadXmlMetaData` 在桌面端没有资源可读，返回安全值。 */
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

    /** 桌面端没有 APK 资源包，返回 null 让 jar 走自己的兜底分支。 */
    public XmlResourceParser loadXmlMetaData(PackageManager pm, String name) {
        return null;
    }
}
