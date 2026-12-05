package com.github.catvod.crawler;

import com.github.avbox.osc.util.AppLog;

public final class SpiderDebug {
    public SpiderDebug() {
    }

    public static void log(String msg) {
        if (msg != null) AppLog.i("spider: " + msg);
    }

    public static void log(Throwable th) {
        if (th != null) AppLog.e("spider", th);
    }

    public static String ec(int i) {
        return "";
    }
}
