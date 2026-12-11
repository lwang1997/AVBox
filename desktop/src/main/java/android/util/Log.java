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

    public static int w(String tag, String msg, Throwable tr) {
        AppLog.w(tag, msg);
        if (tr != null) AppLog.e(tag, tr);
        return 0;
    }

    public static int v(String tag, String msg) {
        AppLog.d(tag, msg);
        return 0;
    }

    public static int println(int priority, String tag, String msg) {
        switch (priority) {
            case 2:
            case 3:
            case 4:
                AppLog.w(tag, msg);
                break;
            case 5:
            case 6:
                AppLog.e(tag + ": " + msg);
                break;
            default:
                AppLog.d(tag, msg);
                break;
        }
        return 0;
    }

    public static String getStackTraceString(Throwable tr) {
        if (tr == null) return "";
        java.io.StringWriter sw = new java.io.StringWriter();
        tr.printStackTrace(new java.io.PrintWriter(sw));
        return sw.toString();
    }

    public static boolean isLoggable(String tag, int level) {
        return true;
    }
}
