package android.app;

import android.content.Context;

import java.io.File;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** 供动态 jar 的 Init.context() 使用的 Application 桩。 */
public class Application extends Context {

    private final List<ActivityLifecycleCallbacks> lifecycleCallbacks = new CopyOnWriteArrayList<>();

    public Application(File baseDir) {
        super(baseDir);
    }

    public void onCreate() {
    }

    /**
     * 悬浮球（`merge/Z/a`）会注册生命周期回调。
     * 桌面端没有 Activity 生命周期，这里只登记、不回调，保证注册调用本身不失败。
     */
    public void registerActivityLifecycleCallbacks(ActivityLifecycleCallbacks callback) {
        if (callback != null && !lifecycleCallbacks.contains(callback)) {
            lifecycleCallbacks.add(callback);
        }
    }

    public void unregisterActivityLifecycleCallbacks(ActivityLifecycleCallbacks callback) {
        lifecycleCallbacks.remove(callback);
    }

    public interface ActivityLifecycleCallbacks {
        void onActivityCreated(Activity activity, android.os.Bundle savedInstanceState);

        void onActivityStarted(Activity activity);

        void onActivityResumed(Activity activity);

        void onActivityPaused(Activity activity);

        void onActivityStopped(Activity activity);

        void onActivitySaveInstanceState(Activity activity, android.os.Bundle outState);

        void onActivityDestroyed(Activity activity);
    }
}
