package android.graphics;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;

import javax.imageio.ImageIO;

/**
 * BitmapFactory 桩：真解码（百度网盘的登录二维码是 jar 下载图片后自己 decode 的）。
 *
 * 桌面端用 ImageIO 解成 {@link BufferedImage}，再灌进我们自己的 {@link Bitmap} 像素数组，
 * 这样 Compose 渲染器就能像手机端一样把二维码画出来。
 */
public class BitmapFactory {

    private BitmapFactory() {
    }

    public static class Options {
        public boolean inJustDecodeBounds;
        public int inSampleSize = 1;
        public int outWidth;
        public int outHeight;
        public Bitmap.Config inPreferredConfig = Bitmap.Config.ARGB_8888;
        public boolean inScaled = true;
        public boolean inMutable;
    }

    public static Bitmap decodeStream(InputStream stream) {
        return decodeStream(stream, null, null);
    }

    public static Bitmap decodeStream(InputStream stream, Rect outPadding, Options opts) {
        if (stream == null) return null;
        try {
            byte[] bytes = stream.readAllBytes();
            return decodeBytes(bytes, opts);
        } catch (IOException exception) {
            return null;
        }
    }

    public static Bitmap decodeByteArray(byte[] data, int offset, int length) {
        return decodeByteArray(data, offset, length, null);
    }

    public static Bitmap decodeByteArray(byte[] data, int offset, int length, Options opts) {
        if (data == null || length <= 0) return null;
        byte[] slice = new byte[length];
        System.arraycopy(data, offset, slice, 0, length);
        return decodeBytes(slice, opts);
    }

    public static Bitmap decodeFile(String pathName) {
        return decodeFile(pathName, null);
    }

    public static Bitmap decodeFile(String pathName, Options opts) {
        if (pathName == null) return null;
        try (InputStream stream = new FileInputStream(new File(pathName))) {
            return decodeStream(stream, null, opts);
        } catch (IOException exception) {
            return null;
        }
    }

    public static Bitmap decodeResource(android.content.res.Resources resources, int id) {
        return null;
    }

    private static Bitmap decodeBytes(byte[] bytes, Options opts) {
        try (ByteArrayInputStream input = new ByteArrayInputStream(bytes)) {
            BufferedImage image = ImageIO.read(input);
            if (image == null) return null;
            int width = image.getWidth();
            int height = image.getHeight();
            if (opts != null) {
                opts.outWidth = width;
                opts.outHeight = height;
                if (opts.inJustDecodeBounds) return null;
            }
            int[] pixels = new int[width * height];
            image.getRGB(0, 0, width, height, pixels, 0, width);
            return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888);
        } catch (IOException exception) {
            return null;
        }
    }
}
