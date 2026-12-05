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

    public static boolean isExternalStorageManager() {
        return true;
    }
}
