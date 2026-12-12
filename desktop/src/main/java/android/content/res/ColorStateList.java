package android.content.res;

/**
 * ColorStateList 桩：只保存一种颜色。
 *
 * jar 里只作为 `TextView.setTextColor(ColorStateList)` / `getTextColors()` 的类型出现，
 * 桌面端没有状态列表（按下/禁用态），用单色即可。
 */
public class ColorStateList {

    private final int color;

    private ColorStateList(int color) {
        this.color = color;
    }

    public static ColorStateList valueOf(int color) {
        return new ColorStateList(color);
    }

    public int getDefaultColor() {
        return color;
    }

    public int getColorForState(int[] stateSet, int defaultColor) {
        return color;
    }

    public boolean isStateful() {
        return false;
    }
}
