package android.util;

/** TypedValue 桩：jar 常拿它把 dp/sp 换算成像素。 */
public class TypedValue {
    public static final int COMPLEX_UNIT_PX = 0;
    public static final int COMPLEX_UNIT_DIP = 1;
    public static final int COMPLEX_UNIT_SP = 2;
    public static final int COMPLEX_UNIT_PT = 3;
    public static final int COMPLEX_UNIT_IN = 4;
    public static final int COMPLEX_UNIT_MM = 5;

    public int type;
    public float data;
    public CharSequence string;

    public static float applyDimension(int unit, float value, DisplayMetrics metrics) {
        if (metrics == null) metrics = new DisplayMetrics();
        switch (unit) {
            case COMPLEX_UNIT_DIP:
                return value * metrics.density;
            case COMPLEX_UNIT_SP:
                return value * metrics.scaledDensity;
            case COMPLEX_UNIT_PT:
                return value * metrics.xdpi * (1.0f / 72);
            case COMPLEX_UNIT_IN:
                return value * metrics.xdpi;
            case COMPLEX_UNIT_MM:
                return value * metrics.xdpi * (1.0f / 25.4f);
            default:
                return value;
        }
    }

    public float getFloat() {
        return data;
    }

    public int getComplexUnit() {
        return type;
    }

    public static float complexToFloat(int complex) {
        return (complex & 0xFFFFFF00) * RADIX_MULTS[(complex >> 4) & 3];
    }

    private static final float[] RADIX_MULTS = {1.0f, 1.0f / 100, 1.0f / 1000000, 1.0f};
}
