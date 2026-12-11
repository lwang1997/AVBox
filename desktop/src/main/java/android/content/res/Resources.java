package android.content.res;

import android.util.DisplayMetrics;

/** Resources 桩：桌面端只提供 DisplayMetrics / Configuration 这类纯数据。 */
public class Resources {

    private final DisplayMetrics metrics = new DisplayMetrics();
    private final Configuration configuration = new Configuration();

    public DisplayMetrics getDisplayMetrics() {
        return metrics;
    }

    public Configuration getConfiguration() {
        return configuration;
    }

    public String getString(int id) {
        return "";
    }

    public CharSequence getText(int id) {
        return "";
    }

    public int getColor(int id) {
        return 0xFF000000;
    }

    public int getDimensionPixelSize(int id) {
        return 0;
    }

    public String getResourcePackageName(int id) {
        return "com.github.avbox.desktop";
    }

    /** 桌面端没有编译期资源表，按 Android 约定返回 0 表示「没找到」。 */
    public int getIdentifier(String name, String defType, String defPackage) {
        return 0;
    }

    public String getString(int id, Object... formatArgs) {
        return "";
    }

    public float getDimension(int id) {
        return 0f;
    }
}
