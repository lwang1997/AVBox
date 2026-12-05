package android.util;

import com.github.avbox.osc.util.AppLog;

/** 动态 jar 的 android.util.Log 转发到桌面日志。 */
public final class Log {
    private Log() {
    }

    public static int d(String tag, String msg) {
        AppLog.d(tag, msg);
        return 0;
    }

    public static int i(String tag, String msg) {
        AppLog.i(tag + ": " + msg);
        return 0;
    }

    public static int w(String tag, String msg) {
        AppLog.w(tag, msg);
        return 0;
    }

    public static int e(String tag, String msg) {
        AppLog.e(tag + ": " + msg);
        return 0;
    }

    public static int e(String tag, String msg, Throwable tr) {
        AppLog.e(tag + ": " + msg, tr);
        return 0;
    }

    public static int d(String tag, String msg, Throwable tr) {
        AppLog.d(tag, msg);
        if (tr != null) AppLog.e(tag, tr);
        return 0;
    }
}
