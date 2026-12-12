package android.widget;

import android.content.Context;
import android.view.ViewGroup;

/**
 * FrameLayout 桩：网页登录弹窗（`merge/C0/j/k`）拿它当根容器。
 *
 * 桌面渲染器按普通 ViewGroup 顺序渲染（没有层叠定位），布局参数保留
 * gravity / margin，保证 jar 的尺寸计算能读到与 Android 同形的字段。
 */
public class FrameLayout extends ViewGroup {

    public FrameLayout(Context context) {
        super(context);
    }

    public static class LayoutParams extends ViewGroup.MarginLayoutParams {

        public static final int UNSPECIFIED_GRAVITY = -1;

        public int gravity = UNSPECIFIED_GRAVITY;

        public LayoutParams(int width, int height) {
            super(width, height);
        }

        public LayoutParams(int width, int height, int gravity) {
            super(width, height);
            this.gravity = gravity;
        }

        public LayoutParams(ViewGroup.LayoutParams source) {
            super(source);
        }

        public LayoutParams(ViewGroup.MarginLayoutParams source) {
            super(source);
        }
    }
}
