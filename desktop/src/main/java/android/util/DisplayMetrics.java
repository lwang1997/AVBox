package android.util;

/** DisplayMetrics 桩：桌面窗口按 1920×1080 / 160dpi 上报，够 jar 算图片尺寸。 */
public class DisplayMetrics {
    public int widthPixels = 1920;
    public int heightPixels = 1080;
    public float density = 1.0f;
    public int densityDpi = 160;
    public float scaledDensity = 1.0f;
    public float xdpi = 160.0f;
    public float ydpi = 160.0f;
}
