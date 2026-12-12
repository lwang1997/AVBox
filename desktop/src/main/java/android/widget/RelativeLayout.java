package android.widget;

import android.content.Context;
import android.view.ViewGroup;

/**
 * RelativeLayout 桩：jar 只用它拼「图标 + 文字」这种两三个控件的小块。
 * 桌面渲染按竖排线性布局近似（顺序与 Android 的相对约束基本一致）。
 */
public class RelativeLayout extends ViewGroup {

    public static final int TRUE = -1;
    public static final int CENTER_IN_PARENT = 13;
    public static final int ALIGN_PARENT_RIGHT = 11;
    public static final int ALIGN_PARENT_LEFT = 9;

    public RelativeLayout(Context context) {
        super(context);
    }

    public static class LayoutParams extends ViewGroup.MarginLayoutParams {
        public int[] rules = new int[32];
        public int gravity;

        public LayoutParams(int width, int height) {
            super(width, height);
        }

        public LayoutParams(ViewGroup.LayoutParams source) {
            super(source);
        }

        public void addRule(int verb) {
            if (verb >= 0 && verb < rules.length) rules[verb] = TRUE;
        }

        public void addRule(int verb, int subject) {
            if (verb >= 0 && verb < rules.length) rules[verb] = subject;
        }
    }
}
