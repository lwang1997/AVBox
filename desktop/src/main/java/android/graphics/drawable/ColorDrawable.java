package android.graphics.drawable;

/**
 * ColorDrawable 桩：jar 大量用它当 View 背景（`new ColorDrawable(0xFF000000)`）。
 * 桌面渲染器把纯色背景转成 Compose 的 background，所以这里真的保存颜色。
 */
public class ColorDrawable extends Drawable {

    private int color;

    public ColorDrawable() {
    }

    public ColorDrawable(int color) {
        this.color = color;
    }

    public int getColor() {
        return color;
    }

    public void setColor(int color) {
        this.color = color;
    }
}
