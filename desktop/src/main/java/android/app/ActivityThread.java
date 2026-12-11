package android.app;

import java.util.Collections;
import java.util.Map;

/**
 * 动态 jar 通过反射访问 `android.app.ActivityThread` 拿当前 Activity（典型用法见
 * `com.github.catvod.spider.Init.getActivity()`）：
 *
 * <pre>
 * Object current = ActivityThread.currentActivityThread();
 * Map mActivities = (Map) ActivityThread.class.getDeclaredField("mActivities").get(current);
 * for (Object r : mActivities.values()) { ... getDeclaredField("activity") ... }
 * </pre>
 *
 * 桌面端没有 Android 主线程 / Activity 栈，这里给一个最小桩：`mActivities` 恒为空，
 * 迭代直接结束、`getActivity()` 返回 null，调用方（权限检查）据此提前 return，
 * 不再抛 ClassNotFoundException。
 *
 * 必须由宿主父加载器提供（SpiderClassLoader 对非 Init/Proxy 类父优先），不放进 jar。
 */
public final class ActivityThread {

    private static final ActivityThread INSTANCE = new ActivityThread();

    /** 供反射读取；迭代为空，等价于「没有前台 Activity」。 */
    @SuppressWarnings("unused")
    private final Map<Object, Object> mActivities = Collections.emptyMap();

    private ActivityThread() {
    }

    public static ActivityThread currentActivityThread() {
        return INSTANCE;
    }
}
