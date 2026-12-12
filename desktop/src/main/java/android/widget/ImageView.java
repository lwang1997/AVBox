package android.widget;

import android.content.Context;
import android.graphics.Bitmap;
import android.view.UiBridge;
import android.view.View;

/** ImageView 桩：保存位图与缩放方式（配置中心的二维码就是这么画出来的）。 */
public class ImageView extends View {

    public enum ScaleType {
        MATRIX,
        FIT_XY,
        FIT_START,
        FIT_CENTER,
        FIT_END,
        CENTER,
        CENTER_CROP,
        CENTER_INSIDE,
    }

    private Bitmap bitmap;
    private android.graphics.drawable.Drawable imageDrawable;
    private ScaleType scaleType = ScaleType.FIT_CENTER;

    public ImageView(Context context) {
        super(context);
    }

    public void setImageBitmap(Bitmap bitmap) {
        this.bitmap = bitmap;
        UiBridge.invalidate();
    }

    public Bitmap getBitmap() {
        return bitmap;
    }

    public void setImageDrawable(android.graphics.drawable.Drawable drawable) {
        this.imageDrawable = drawable;
        UiBridge.invalidate();
    }

    public android.graphics.drawable.Drawable getDrawable() {
        return imageDrawable;
    }

    public void setScaleType(ScaleType scaleType) {
        this.scaleType = scaleType;
        UiBridge.invalidate();
    }

    public ScaleType getScaleType() {
        return scaleType;
    }

    public void setImageResource(int resId) {
    }

    public void setAdjustViewBounds(boolean adjust) {
    }
}
