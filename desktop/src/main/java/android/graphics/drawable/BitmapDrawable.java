package android.graphics.drawable;

import android.content.res.Resources;
import android.graphics.Bitmap;

/** BitmapDrawable 桩：包一层 {@link Bitmap}，jar 拿它当二维码/头像背景。 */
public class BitmapDrawable extends Drawable {

    private final Bitmap bitmap;

    public BitmapDrawable(Resources resources, Bitmap bitmap) {
        this.bitmap = bitmap;
    }

    public BitmapDrawable(Bitmap bitmap) {
        this.bitmap = bitmap;
    }

    public Bitmap getBitmap() {
        return bitmap;
    }

    @Override
    public int getIntrinsicWidth() {
        return bitmap == null ? 0 : bitmap.getWidth();
    }

    @Override
    public int getIntrinsicHeight() {
        return bitmap == null ? 0 : bitmap.getHeight();
    }
}
