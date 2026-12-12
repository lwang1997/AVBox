package android.graphics;

/**
 * Path 桩：只记录路径命令的调用形状，不做光栅化。
 *
 * 调到它的只有 `merge/Z/c` 画图标；桌面端不渲染，所以所有绘制方法都是空操作。
 */
public class Path {

    public enum FillType {
        WINDING,
        EVEN_ODD,
        INVERSE_WINDING,
        INVERSE_EVEN_ODD
    }

    private FillType fillType = FillType.WINDING;

    public Path() {
    }

    public void moveTo(float x, float y) {
    }

    public void lineTo(float x, float y) {
    }

    public void rLineTo(float dx, float dy) {
    }

    public void cubicTo(float x1, float y1, float x2, float y2, float x3, float y3) {
    }

    public void close() {
    }

    public void reset() {
    }

    public void setFillType(FillType fillType) {
        if (fillType != null) this.fillType = fillType;
    }

    public FillType getFillType() {
        return fillType;
    }
}
