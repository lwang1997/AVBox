package android.app;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * ActivityThread 桩：动态 jar 通过反射拿「当前 Activity」：
 *
 * <pre>
 * Object current = ActivityThread.currentActivityThread();
 * Map mActivities = (Map) ActivityThread.class.getDeclaredField("mActivities").get(current);
 * for (Object r : mActivities.values()) { r.activity / r.paused }
 * </pre>
 *
 * 配置中心（`csp_Config`）的每个弹窗都要 `Init.getConfigActivity()` 当 Context，
 * 返回 null 会直接 NPE，所以这里必须给一个真实存在的 Activity 记录。
 *
 * 必须由宿主父加载器提供（SpiderClassLoader 对非 Init/Proxy 类父优先），不放进 jar。
 */
public final class ActivityThread {

    /** 桌面端唯一的「前台 Activity」：jar 只把它当 Context 用。 */
    private static final Activity CONFIG_ACTIVITY = new Activity();

    private static final ActivityThread INSTANCE = new ActivityThread();

    private final Map<Integer, ActivityClientRecord> mActivities = new LinkedHashMap<>();

    private ActivityThread() {
        mActivities.put(1, new ActivityClientRecord(CONFIG_ACTIVITY));
    }

    public static ActivityThread currentActivityThread() {
        return INSTANCE;
    }

    public static Activity configActivity() {
        return CONFIG_ACTIVITY;
    }

    /** 反射读取的 Activity 记录：字段名与 Android 保持一致（activity / paused）。 */
    public static final class ActivityClientRecord {
        public Activity activity;
        public boolean paused;

        ActivityClientRecord(Activity activity) {
            this.activity = activity;
            this.paused = false;
        }
    }
}
