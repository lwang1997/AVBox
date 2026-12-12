package android.widget;

import android.content.Context;

/**
 * Toast 桩：桌面端没有系统级浮层，只把文案写进日志。
 *
 * 与 AlertDialog 的区别：需要用户点选的对话框已经由 `android/app/AlertDialog`
 * + 桌面端 Compose 宿主（AndroidDialogHost）真渲染出来了；Toast 只是「发完就走」的提示，
 * 写日志即可，不会让 jar 卡住等输入。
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
