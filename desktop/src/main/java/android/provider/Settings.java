package android.provider;

import android.content.ContentResolver;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * Settings 桩：只覆盖 jar 里读设备标识 / 系统开关的用法。
 *
 * `Settings.Secure.getString(cr, "android_id")` 是动态 jar 最常见的取值（用来拼设备指纹），
 * 这里给一个**稳定且进程间一致**的伪 ID，避免每次启动都被站点当成新设备。
 */
public class Settings {

    public static class Secure {
        public static final String ANDROID_ID = "android_id";

        public static String getString(ContentResolver resolver, String name) {
            if (ANDROID_ID.equals(name)) return deviceId();
            return null;
        }

        public static int getInt(ContentResolver resolver, String name, int def) {
            return def;
        }

        public static long getLong(ContentResolver resolver, String name, long def) {
            return def;
        }

        public static boolean putString(ContentResolver resolver, String name, String value) {
            return true;
        }
    }

    public static class System {
        public static String getString(ContentResolver resolver, String name) {
            return null;
        }

        public static int getInt(ContentResolver resolver, String name, int def) {
            return def;
        }

        public static boolean putString(ContentResolver resolver, String name, String value) {
            return true;
        }
    }

    public static class Global {
        public static String getString(ContentResolver resolver, String name) {
            return null;
        }

        public static int getInt(ContentResolver resolver, String name, int def) {
            return def;
        }

        public static boolean putString(ContentResolver resolver, String name, String value) {
            return true;
        }
    }

    /** 由机器名 + 用户名派生 16 位十六进制，形如真实 android_id。 */
    private static String deviceId() {
        try {
            // 注意：本类里有嵌套类 System，这里必须写全 java.lang.System
            String seed = java.lang.System.getProperty("user.name", "")
                    + "|" + java.lang.System.getProperty("os.name", "")
                    + "|" + java.lang.System.getProperty("user.home", "");
            byte[] digest = MessageDigest.getInstance("MD5").digest(seed.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(16);
            for (int i = 0; i < 8; i++) {
                sb.append(String.format("%02x", digest[i]));
            }
            return sb.toString();
        } catch (Exception e) {
            return "9774d56d682e549c";
        }
    }
}
