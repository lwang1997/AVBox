package android.app;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;

import java.io.File;

/** 动态 jar 的 Activity 桩：桌面端没有 Activity 生命周期，只用于满足类引用。 */
public class Activity extends Context {

    private final ComponentName componentName = new ComponentName(getPackageName(), "com.github.avbox.desktop.MainActivity");

    public Activity() {
        super(new File(System.getProperty("user.home"), ".avbox/android"));
    }

    public ComponentName getComponentName() {
        return componentName;
    }

    /** 桌面端没有真实的 Activity 内容视图，查找一律返回 null。 */
    public android.view.View findViewById(int id) {
        return null;
    }

    public boolean isFinishing() {
        return false;
    }

    public boolean isDestroyed() {
        return false;
    }

    public void finish() {
    }

    public void runOnUiThread(Runnable action) {
        if (action != null) action.run();
    }

    public ApplicationInfo getApplicationInfo() {
        return new ApplicationInfo(getPackageName());
    }

    public int checkSelfPermission(String permission) {
        return PackageManager.PERMISSION_GRANTED;
    }

    public void requestPermissions(String[] permissions, int requestCode) {
    }

    public void startActivity(Intent intent) {
    }
}
