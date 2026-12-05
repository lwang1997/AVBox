package com.github.catvod.spider;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;

import com.github.avbox.osc.util.AppLog;

/**
 * 旧版 catvod spider.jar 的 Init 兜底实现。
 *
 * 有些单 spider jar 不自带 Init，只引用 Init.d / Init.e / Init.show；
 * 完整 jar 自带 Init 时，动态加载器会优先用 jar 内的版本（child-first），不会走到这里。
 */
public class Init {
    public static SharedPreferences d;
    public static String e = "";
    public static Application c;

    private static final Init INSTANCE = new Init();

    private Init() {
    }

    public static Init get() {
        return INSTANCE;
    }

    public static void init(Context context) {
        Application application = context instanceof Application
                ? (Application) context
                : new Application(new java.io.File(System.getProperty("user.home"), ".avbox/android"));
        c = application;
        d = context.getSharedPreferences("spider", Context.MODE_PRIVATE);
    }

    public static Application context() {
        if (c == null) init(new Application(new java.io.File(System.getProperty("user.home"), ".avbox/android")));
        return c;
    }

    public static void execute(Runnable runnable) {
        if (runnable != null) runnable.run();
    }

    public static void run(Runnable runnable) {
        if (runnable != null) runnable.run();
    }

    public static void run(Runnable runnable, int delayMillis) {
        if (runnable == null) return;
        if (delayMillis <= 0) {
            runnable.run();
            return;
        }
        Thread thread = new Thread(() -> {
            try {
                Thread.sleep(delayMillis);
            } catch (InterruptedException ignored) {
            }
            runnable.run();
        }, "spider-init-run");
        thread.setDaemon(true);
        thread.start();
    }

    public static void show(String text) {
        if (text != null) AppLog.i("Init.show: " + text);
    }
}
