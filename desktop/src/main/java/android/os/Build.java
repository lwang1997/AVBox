package android.os;

/** Build 桩：与上游桌面版一致，报「Android 14 设备」；jar 常用它拼设备指纹。 */
public class Build {
    public static final String MODEL = "AVBox Desktop";
    public static final String MANUFACTURER = "AVBox";
    public static final String BRAND = "AVBox";
    public static final String DEVICE = "desktop";
    public static final String PRODUCT = "AVBox";
    public static final String BOARD = "AVBox";
    public static final String DISPLAY = "AVBox-1.0";
    public static final String FINGERPRINT = "AVBox/desktop/desktop:14/1.0:user/release-keys";
    public static final String HARDWARE = "avbox";
    public static final String HOST = "localhost";
    public static final String ID = "AVBox";
    public static final String SERIAL = "unknown";
    public static final String TAGS = "release-keys";
    public static final String TYPE = "user";
    public static final String USER = "avbox";
    public static final long TIME = 0L;
    public static final String[] SUPPORTED_ABIS = {"arm64-v8a", "armeabi-v7a", "x86_64"};
    public static final String[] SUPPORTED_32_BIT_ABIS = {"armeabi-v7a", "x86"};
    public static final String[] SUPPORTED_64_BIT_ABIS = {"arm64-v8a", "x86_64"};
    public static final String CPU_ABI = "arm64-v8a";
    public static final String CPU_ABI2 = "armeabi-v7a";

    public static class VERSION {
        public static final int SDK_INT = 34;
        public static final String RELEASE = "14";
        public static final String CODENAME = "REL";
        public static final String INCREMENTAL = "1";
        public static final String SDK = "34";
        public static final int PREVIEW_SDK_INT = 0;
        public static final String SECURITY_PATCH = "2024-01-01";
    }

    /** `Build.VERSION_CODES` 常用常量（jar 会写 `SDK_INT >= Build.VERSION_CODES.TIRAMISU`）。 */
    public static class VERSION_CODES {
        public static final int LOLLIPOP = 21;
        public static final int M = 23;
        public static final int N = 24;
        public static final int O = 26;
        public static final int P = 28;
        public static final int Q = 29;
        public static final int R = 30;
        public static final int S = 31;
        public static final int S_V2 = 32;
        public static final int TIRAMISU = 33;
        public static final int UPSIDE_DOWN_CAKE = 34;
    }
}
