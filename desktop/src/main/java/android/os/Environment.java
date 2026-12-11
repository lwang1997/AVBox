package android.os;

import java.io.File;

public final class Environment {
    private Environment() {
    }

    public static File getExternalStorageDirectory() {
        File dir = new File(System.getProperty("user.home"), "AVBox");
        dir.mkdirs();
        return dir;
    }

    public static File getExternalStoragePublicDirectory(String type) {
        File dir = new File(getExternalStorageDirectory(), type == null ? "" : type);
        dir.mkdirs();
        return dir;
    }

    public static File getExternalFilesDir(String type) {
        return getExternalStoragePublicDirectory(type);
    }

    public static File getDownloadCacheDirectory() {
        return getExternalStoragePublicDirectory("cache");
    }

    public static String getExternalStorageState() {
        return "mounted";
    }

    public static boolean isExternalStorageManager() {
        return true;
    }

    public static boolean isExternalStorageEmulated() {
        return true;
    }
}
