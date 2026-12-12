package android.graphics.drawable;

/**
 * GradientDrawable 桩：桌面端没有 Android 绘图体系，jar 也只是拿它当控件背景
 * （setShape / setColor / setCornerRadius / setStroke）。全部空实现即可，
 * 但要保证签名齐全，否则反射/直接调用会 NoSuchMethodError。
 */
public class GradientDrawable extends Drawable {

    public static final int RECTANGLE = 0;
    public static final int OVAL = 1;
    public static final int LINE = 2;
    public static final int RING = 3;

    public static final int LINEAR_GRADIENT = 0;
    public static final int RADIAL_GRADIENT = 1;
    public static final int SWEEP_GRADIENT = 2;

    private int shape = RECTANGLE;
    private int color;
    private boolean hasColor;
    private float cornerRadius;

    public GradientDrawable() {
    }

    public GradientDrawable(Orientation orientation, int[] colors) {
    }

    public void setShape(int shape) {
        this.shape = shape;
    }

    public int getShape() {
        return shape;
    }

    public void setColor(int argb) {
        this.color = argb;
        this.hasColor = true;
    }

    public int getColor() {
        return color;
    }

    public boolean hasColor() {
        return hasColor;
    }

    public float getCornerRadius() {
        return cornerRadius;
    }

    public void setColors(int[] colors) {
    }

    public void setCornerRadius(float radius) {
        this.cornerRadius = radius;
    }

    public void setCornerRadii(float[] radii) {
    }

    public void setStroke(int width, int color) {
    }

    public void setStroke(int width, int color, float dashWidth, float dashGap) {
    }

    public void setGradientType(int gradient) {
    }

    public void setOrientation(Orientation orientation) {
    }

    public void setSize(int width, int height) {
    }

    public void setUseLevel(boolean useLevel) {
    }

    public void setAlpha(int alpha) {
    }

    public enum Orientation {
        TOP_BOTTOM,
        TR_BL,
        RIGHT_LEFT,
        BR_TL,
        BOTTOM_TOP,
        BL_TR,
        LEFT_RIGHT,
        TL_BR,
    }
}
