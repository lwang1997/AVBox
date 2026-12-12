package android.graphics;

/**
 * Paint 桩：桌面端没有 Skia，绘制参数只保存不使用。
 *
 * 现有调用方只有 `merge/Z/c`（给「弹幕搜索」图标描路径），画出来是透明位图，
 * 图标不可见但整条链路不抛异常——这正是阶段 2.3 要的结果。
 */
public class Paint {

    public enum Style {
        FILL,
        STROKE,
        FILL_AND_STROKE
    }

    private int color = 0xFF000000;
    private Style style = Style.FILL;
    private boolean antiAlias;

    public Paint() {
    }

    public Paint(int flags) {
    }

    public void setAntiAlias(boolean antiAlias) {
        this.antiAlias = antiAlias;
    }

    public boolean isAntiAlias() {
        return antiAlias;
    }

    public void setColor(int color) {
        this.color = color;
    }

    public int getColor() {
        return color;
    }

    public void setStyle(Style style) {
        if (style != null) this.style = style;
    }

    public Style getStyle() {
        return style;
    }
}
