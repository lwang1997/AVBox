package android.content.res;

/** Configuration 桩：桌面端恒为「中文 + 横屏」。 */
public class Configuration {
    public static final int ORIENTATION_UNDEFINED = 0;
    public static final int ORIENTATION_PORTRAIT = 1;
    public static final int ORIENTATION_LANDSCAPE = 2;

    public static final int UI_MODE_NIGHT_NO = 1;
    public static final int UI_MODE_NIGHT_YES = 32;

    public int orientation = ORIENTATION_LANDSCAPE;
    public int uiMode = UI_MODE_NIGHT_YES;
    public int screenWidthDp = 1280;
    public int screenHeightDp = 720;
    public int smallestScreenWidthDp = 720;
    public int densityDpi = 160;

    public java.util.Locale locale = java.util.Locale.SIMPLIFIED_CHINESE;
}
