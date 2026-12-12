package android.view;

import android.util.DisplayMetrics;

/**
 * Display 桩：桌面窗口按 {@link DisplayMetrics} 的默认值（1920×1080）上报，
 * jar 用它算弹窗宽度（`merge/Z/e` 搜索页、`merge/C0/j/k` 登录页）。
 */
public class Display {

    private final DisplayMetrics metrics;

    public Display(DisplayMetrics metrics) {
        this.metrics = metrics == null ? new DisplayMetrics() : metrics;
    }

    public int getWidth() {
        return metrics.widthPixels;
    }

    public int getHeight() {
        return metrics.heightPixels;
    }

    public void getMetrics(DisplayMetrics outMetrics) {
        if (outMetrics == null) return;
        outMetrics.widthPixels = metrics.widthPixels;
        outMetrics.heightPixels = metrics.heightPixels;
        outMetrics.density = metrics.density;
        outMetrics.densityDpi = metrics.densityDpi;
        outMetrics.scaledDensity = metrics.scaledDensity;
        outMetrics.xdpi = metrics.xdpi;
        outMetrics.ydpi = metrics.ydpi;
    }
}
