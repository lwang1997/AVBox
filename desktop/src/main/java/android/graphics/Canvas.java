package android.graphics;

/**
 * Canvas 桩：桌面端没有绘图引擎，所有绘制都是空操作。
 *
 * 现状调用方只有 `merge/Z/c`（悬浮球里的「弹幕搜索」小图标）：路径画不出来，
 * 但构造、绘制都不抛异常，不会再出现 `NoClassDefFoundError` 被 jar 的 try/catch 吞掉。
 */
public class Canvas {

    private final Bitmap bitmap;

    public Canvas() {
        this.bitmap = null;
    }

    public Canvas(Bitmap bitmap) {
        this.bitmap = bitmap;
    }

    public void drawPath(Path path, Paint paint) {
    }

    public void drawColor(int color) {
    }

    public int getWidth() {
        return bitmap == null ? 0 : bitmap.getWidth();
    }

    public int getHeight() {
        return bitmap == null ? 0 : bitmap.getHeight();
    }
}
