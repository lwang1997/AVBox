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
    public static final String WIFI_SERVICE = "wifi";
    public static final String CLIPBOARD_SERVICE = "clipboard";
    public static final String TELEPHONY_SERVICE = "phone";
    public static final String INPUT_METHOD_SERVICE = "input_method";
    public static final String WINDOW_SERVICE = "window";

    private final File baseDir;
    private final Map<String, SharedPreferences> prefs = new HashMap<>();
    private final PackageManager packageManager = new PackageManager();
    private final ContentResolver contentResolver = new ContentResolver();
    private final ClipboardManager clipboardManager = new ClipboardManager();
    private final android.telephony.TelephonyManager telephonyManager = new android.telephony.TelephonyManager();
    private final android.view.inputmethod.InputMethodManager inputMethodManager =
            new android.view.inputmethod.InputMethodManager();
    private final android.content.res.Resources resources = new android.content.res.Resources();
    private final android.view.WindowManager windowManager =
            android.view.WindowManager.desktop(resources.getDisplayMetrics());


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
        if (WIFI_SERVICE.equals(name)) return new android.net.wifi.WifiManager();
        if (CLIPBOARD_SERVICE.equals(name)) return clipboardManager;
        if (TELEPHONY_SERVICE.equals(name)) return telephonyManager;
        if (INPUT_METHOD_SERVICE.equals(name)) return inputMethodManager;
        if (WINDOW_SERVICE.equals(name)) return windowManager;
        return null;
    }

    public android.view.WindowManager getWindowManager() {
        return windowManager;
    }

    public ContentResolver getContentResolver() {
        return contentResolver;
    }

    public android.content.res.Resources getResources() {
        return resources;
    }

    public Object getSystemService(Class<?> serviceClass) {
        if (serviceClass == android.net.ConnectivityManager.class) return new android.net.ConnectivityManager();
        if (serviceClass == android.net.wifi.WifiManager.class) return new android.net.wifi.WifiManager();
        if (serviceClass == ClipboardManager.class) return clipboardManager;
        if (serviceClass == android.telephony.TelephonyManager.class) return telephonyManager;
        if (serviceClass == android.view.inputmethod.InputMethodManager.class) return inputMethodManager;
        if (serviceClass == android.view.WindowManager.class) return windowManager;
        if (serviceClass == android.content.res.Resources.class) return resources;
        return null;
    }

    public void startActivity(Intent intent) {
    }
}
