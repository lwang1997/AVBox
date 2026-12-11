package android.webkit;

/** 已废弃的 CookieSyncManager：老 jar 还在 `getInstance().sync()`，桌面端无需同步。 */
public class CookieSyncManager {

    private static final CookieSyncManager INSTANCE = new CookieSyncManager();

    public static CookieSyncManager createInstance(android.content.Context context) {
        return INSTANCE;
    }

    public static CookieSyncManager getInstance() {
        return INSTANCE;
    }

    public void sync() {
    }

    public void startSync() {
    }

    public void stopSync() {
    }

    public void resetSync() {
    }
}
