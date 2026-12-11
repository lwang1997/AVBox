package android.widget;

import android.content.Context;

/**
 * Toast 桩：桌面端没有浮层，只把文案写进日志。
 *
 * 与 AlertDialog 的区别：Toast 是「发完就走」的通知，不会让 spider 卡在等用户选择，
 * 所以可以安全降级；需要用户点选的 Dialog 一律不桩（见 DesktopJarSpiderLoader 的说明）。
 */
public class Toast {

    public static final int LENGTH_SHORT = 0;
    public static final int LENGTH_LONG = 1;

    private CharSequence text = "";

    public static Toast makeText(Context context, CharSequence text, int duration) {
        Toast toast = new Toast();
        toast.text = text;
        return toast;
    }

    public static Toast makeText(Context context, int resId, int duration) {
        return new Toast();
    }

    public void setText(CharSequence text) {
        this.text = text;
    }

    public void setText(int resId) {
    }

    public void setDuration(int duration) {
    }

    public void show() {
        if (text != null && text.length() > 0) {
            com.github.avbox.osc.util.AppLog.i("Toast: " + text);
        }
    }

    public void cancel() {
    }
}
