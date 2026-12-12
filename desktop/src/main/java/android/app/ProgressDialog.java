package android.app;

import android.content.Context;
import android.view.UiBridge;

/**
 * ProgressDialog 桩：`Market` / 网盘下载用它显示进度。
 *
 * 桌面端没有系统进度条，这里只保留 Android 的状态字段（最大值、当前进度、样式），
 * 宿主需要时可以通过 getter 读出来画；jar 的 show()/dismiss() 仍走 {@link Dialog} 的
 * {@link UiBridge} 通道，不会因为缺类被 try/catch 静默吞掉。
 */
public class ProgressDialog extends Dialog {

    public static final int STYLE_SPINNER = 0;
    public static final int STYLE_HORIZONTAL = 1;

    private int style = STYLE_SPINNER;
    private int max = 100;
    private int progress;
    private boolean indeterminate;

    public ProgressDialog(Context context) {
        super(context);
    }

    public void setProgressStyle(int style) {
        this.style = style;
        UiBridge.invalidate();
    }

    public int getProgressStyle() {
        return style;
    }

    public void setMax(int max) {
        this.max = max;
        UiBridge.invalidate();
    }

    public int getMax() {
        return max;
    }

    public void setProgress(int progress) {
        this.progress = progress;
        UiBridge.invalidate();
    }

    public int getProgress() {
        return progress;
    }

    public void setIndeterminate(boolean indeterminate) {
        this.indeterminate = indeterminate;
        UiBridge.invalidate();
    }

    public boolean isIndeterminate() {
        return indeterminate;
    }
}
