package android.graphics.drawable;

/** Drawable 桩：桌面端没有绘图体系，只保证类型存在（jar 会把它当字段/参数类型）。 */
public class Drawable {

    public ConstantState getConstantState() {
        return null;
    }

    public void setBounds(int left, int top, int right, int bottom) {
    }

    public void setAlpha(int alpha) {
    }

    public void setColorFilter(Object colorFilter) {
    }

    public int getIntrinsicWidth() {
        return 0;
    }

    public int getIntrinsicHeight() {
        return 0;
    }

    public int getOpacity() {
        return -1;
    }

    public static abstract class ConstantState {
        public abstract Drawable newDrawable();
    }
}
