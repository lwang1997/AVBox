package android.content;

import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;

import java.io.File;
import java.util.HashMap;
import java.util.Map;

/** 动态 jar 的 Context 桩：只保留文件目录、SharedPreferences 与轻量包信息。 */
public class Context {
    public static final int MODE_PRIVATE = 0;
    public static final String CONNECTIVITY_SERVICE = "connectivity";

    private final File baseDir;
    private final Map<String, SharedPreferences> prefs = new HashMap<>();
    private final PackageManager packageManager = new PackageManager();

    public Context(File baseDir) {
        this.baseDir = baseDir;
        this.baseDir.mkdirs();
    }

    public File getFilesDir() {
        File f = new File(baseDir, "files");
        f.mkdirs();
        return f;
    }

    public File getCacheDir() {
        File f = new File(baseDir, "cache");
        f.mkdirs();
        return f;
    }

    public File getExternalFilesDir(String type) {
        File f = type == null ? new File(baseDir, "external") : new File(new File(baseDir, "external"), type);
        f.mkdirs();
        return f;
    }

    public File getDir(String name, int mode) {
        File f = new File(baseDir, name);
        f.mkdirs();
        return f;
    }

    public synchronized SharedPreferences getSharedPreferences(String name, int mode) {
        return prefs.computeIfAbsent(name, n -> new SimpleSharedPreferences(new File(baseDir, n + ".prefs")));
    }

    public Context getApplicationContext() {
        return this;
    }

    public String getPackageName() {
        return "com.github.avbox.desktop";
    }

    public PackageManager getPackageManager() {
        return packageManager;
    }

    public ApplicationInfo getApplicationInfo() {
        return new ApplicationInfo(getPackageName());
    }

    public int checkCallingOrSelfPermission(String permission) {
        return PackageManager.PERMISSION_GRANTED;
    }

    public int checkSelfPermission(String permission) {
        return PackageManager.PERMISSION_GRANTED;
    }

    public Object getSystemService(String name) {
        if (CONNECTIVITY_SERVICE.equals(name)) return new android.net.ConnectivityManager();
        return null;
    }

    public void startActivity(Intent intent) {
    }
}
