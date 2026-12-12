package android.view;

import android.graphics.drawable.Drawable;

/**
 * Window 桩：只保存弹窗尺寸与背景（jar 用 `limitDialogWidthAuto` 改 width、
 * 用 GradientDrawable 设圆角背景）。
 */
public class Window {

    private final WindowManager.LayoutParams attributes = new WindowManager.LayoutParams();

    private Drawable background;
    private int softInputMode;
    private int width = WindowManager.LayoutParams.MATCH_PARENT;
    private int height = WindowManager.LayoutParams.WRAP_CONTENT;

    public WindowManager.LayoutParams getAttributes() {
        return attributes;
    }

    public void setAttributes(WindowManager.LayoutParams params) {
        if (params == null) return;
        this.width = params.width;
        this.height = params.height;
        UiBridge.invalidate();
    }

    public void setLayout(int width, int height) {
        this.width = width;
        this.height = height;
        this.attributes.width = width;
        this.attributes.height = height;
    }

    public void setBackgroundDrawable(Drawable drawable) {
        this.background = drawable;
        UiBridge.invalidate();
    }

    public Drawable getBackground() {
        return background;
    }

    public void setSoftInputMode(int mode) {
        this.softInputMode = mode;
    }

    public int getSoftInputMode() {
        return softInputMode;
    }

    public int getLayoutWidth() {
        return width;
    }

    public int getLayoutHeight() {
        return height;
    }

    public void addFlags(int flags) {
    }

    public void clearFlags(int flags) {
    }

    public void setDimAmount(float amount) {
    }

    public void setWindowAnimations(int resId) {
    }

    public View getDecorView() {
        return null;
    }
}
