package android.graphics;

/** Typeface 桩：只区分是否加粗（渲染器映射到 FontWeight）。 */
public class Typeface {

    public static final int NORMAL = 0;
    public static final int BOLD = 1;
    public static final int ITALIC = 2;
    public static final int BOLD_ITALIC = 3;

    public static final Typeface DEFAULT = new Typeface(false);
    public static final Typeface DEFAULT_BOLD = new Typeface(true);
    public static final Typeface SANS_SERIF = new Typeface(false);
    public static final Typeface SERIF = new Typeface(false);
    public static final Typeface MONOSPACE = new Typeface(false);

    private final boolean bold;

    private Typeface(boolean bold) {
        this.bold = bold;
    }

    public boolean isBold() {
        return bold;
    }

    public int getStyle() {
        return bold ? BOLD : NORMAL;
    }

    public static Typeface create(String familyName, int style) {
        return style == BOLD || style == BOLD_ITALIC ? DEFAULT_BOLD : DEFAULT;
    }

    public static Typeface defaultFromStyle(int style) {
        return style == BOLD || style == BOLD_ITALIC ? DEFAULT_BOLD : DEFAULT;
    }
}
