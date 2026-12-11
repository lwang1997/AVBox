package android.graphics;

/**
 * Bitmap 桩：只保留类型与 `createBitmap`/`Config`，桌面端不做像素级绘制。
 *
 * 真要用像素的 jar（二维码/海报合成）会拿到空位图 —— 属于已知边界，
 * 但至少不会 NoClassDefFoundError 把整站拖死。
 */
public class Bitmap {

    public enum Config {
        ALPHA_8,
        RGB_565,
        ARGB_4444,
        ARGB_8888,
        RGBA_F16,
        HARDWARE
    }

    private final int width;
    private final int height;

    private Bitmap() {
        this(0, 0);
    }

    private Bitmap(int width, int height) {
        this.width = width;
        this.height = height;
    }

    public static Bitmap createBitmap(int width, int height, Config config) {
        return new Bitmap(width, height);
    }

    public static Bitmap createBitmap(Bitmap source, int x, int y, int width, int height) {
        return new Bitmap(width, height);
    }

    public int getWidth() {
        return width;
    }

    public int getHeight() {
        return height;
    }

    public Config getConfig() {
        return Config.ARGB_8888;
    }

    public void setPixels(int[] pixels, int offset, int stride, int x, int y, int width, int height) {
    }

    public void getPixels(int[] pixels, int offset, int stride, int x, int y, int width, int height) {
    }

    public void recycle() {
    }

    public boolean isRecycled() {
        return false;
    }
}
