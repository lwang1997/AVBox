package android.content;

import android.content.pm.ApplicationInfo;

/**
 * ComponentName 桩：jar 用它拼 `am start` 一类 Intent，桌面端点了也不会有结果。
 *
 * 不实现 `intent.setComponent(...)` 的完整语义 —— 提供它是为了让 `new ComponentName(ctx, X.class)`
 * 这类构造不抛 NoClassDefFoundError。
 */
public class ComponentName {

    private final String pkg;
    private final String cls;

    public ComponentName(String pkg, String cls) {
        this.pkg = pkg;
        this.cls = cls;
    }

    public ComponentName(Context context, Class<?> cls) {
        this(context == null ? "" : context.getPackageName(), cls == null ? "" : cls.getName());
    }

    public ComponentName(Context context, String cls) {
        this(context == null ? "" : context.getPackageName(), cls);
    }

    public ComponentName(ApplicationInfo info, String cls) {
        this(info == null ? "" : info.packageName, cls);
    }

    public String getPackageName() {
        return pkg;
    }

    public String getClassName() {
        return cls;
    }

    public String flattenToString() {
        return pkg + "/" + cls;
    }

    public String flattenToShortString() {
        return flattenToString();
    }
}
