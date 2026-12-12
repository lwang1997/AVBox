package android.widget;

import android.content.Context;

/**
 * HorizontalScrollView 桩：`merge/Z/e` 用它横向滚动平台按钮列表。
 *
 * 桌面端没有真实滚动容器，smoothScrollTo 只记录目标位置（宿主若需要可读 getScrollX），
 * addView 沿用 FrameLayout/ViewGroup 的实现。
 */
public class HorizontalScrollView extends FrameLayout {

    private int scrollX;
    private int scrollY;

    public HorizontalScrollView(Context context) {
        super(context);
    }

    public void smoothScrollTo(int x, int y) {
        scrollTo(x, y);
    }

    public void scrollTo(int x, int y) {
        this.scrollX = x;
        this.scrollY = y;
    }

    public int getScrollX() {
        return scrollX;
    }

    public int getScrollY() {
        return scrollY;
    }
}
