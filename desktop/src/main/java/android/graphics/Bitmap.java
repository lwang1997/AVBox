package android.graphics;

/**
 * Bitmap 桩：真的保存像素（ARGB int[]），配置中心的二维码要显示出来，
 * 桌面渲染器会把 {@link #getPixelsCopy()} 转成 Compose 的 ImageBitmap。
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
    private int[] pixels;

    private Bitmap(int width, int height) {
        this.width = width;
        this.height = height;
        this.pixels = width > 0 && height > 0 ? new int[width * height] : new int[0];
    }

    public static Bitmap createBitmap(int width, int height, Config config) {
        return new Bitmap(width, height);
    }

    public static Bitmap createBitmap(Bitmap source, int x, int y, int width, int height) {
        return new Bitmap(width, height);
    }

    public static Bitmap createBitmap(int[] colors, int width, int height, Config config) {
        Bitmap bitmap = new Bitmap(width, height);
        System.arraycopy(colors, 0, bitmap.pixels, 0, Math.min(colors.length, bitmap.pixels.length));
        return bitmap;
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

    public void setPixels(int[] colors, int offset, int stride, int x, int y, int width, int height) {
        if (colors == null) return;
        for (int row = 0; row < height; row++) {
            for (int column = 0; column < width; column++) {
                int src = offset + row * stride + column;
                int dstX = x + column;
                int dstY = y + row;
                if (src < 0 || src >= colors.length) continue;
                if (dstX < 0 || dstX >= this.width || dstY < 0 || dstY >= this.height) continue;
                pixels[dstY * this.width + dstX] = colors[src];
            }
        }
    }

    public void getPixels(int[] colors, int offset, int stride, int x, int y, int width, int height) {
        if (colors == null) return;
        for (int row = 0; row < height; row++) {
            for (int column = 0; column < width; column++) {
                int srcX = x + column;
                int srcY = y + row;
                int dst = offset + row * stride + column;
                if (dst < 0 || dst >= colors.length) continue;
                if (srcX < 0 || srcX >= this.width || srcY < 0 || srcY >= this.height) continue;
                colors[dst] = pixels[srcY * this.width + srcX];
            }
        }
    }

    public int getPixel(int x, int y) {
        if (x < 0 || x >= width || y < 0 || y >= height) return 0;
        return pixels[y * width + x];
    }

    /** 渲染器读像素（返回内部数组的副本，避免渲染时被 jar 并发改）。 */
    public int[] getPixelsCopy() {
        return pixels.clone();
    }

    public void recycle() {
    }

    public boolean isRecycled() {
        return false;
    }
}
