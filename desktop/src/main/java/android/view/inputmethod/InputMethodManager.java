package android.view.inputmethod;

import android.os.IBinder;
import android.view.View;

/**
 * InputMethodManager 桩：桌面端的软键盘由系统窗口托管，这里只保证调用能返回。
 *
 * `merge/Z/e` 搜索页会拿它收起键盘，返回值无人使用。
 */
public class InputMethodManager {

    public static final int SHOW_IMPLICIT = 0x0001;
    public static final int SHOW_FORCED = 0x0002;
    public static final int HIDE_IMPLICIT_ONLY = 0x0001;
    public static final int HIDE_NOT_ALWAYS = 0x0002;

    public boolean showSoftInput(View view, int flags) {
        return true;
    }

    public boolean showSoftInput(View view, int flags, Object resultReceiver) {
        return true;
    }

    public boolean hideSoftInputFromWindow(IBinder windowToken, int flags) {
        return true;
    }

    public void toggleSoftInput(int showFlags, int hideFlags) {
    }

    public boolean isActive() {
        return false;
    }
}
