package android.os;

/** 桌面端没有消息循环，post 直接在当前线程执行（jar 的 Init 只会用它做轻量调度）。 */
public class Handler {
    public Handler() {
    }

    public Handler(Looper looper) {
    }

    public boolean post(Runnable runnable) {
        if (runnable != null) runnable.run();
        return true;
    }

    public boolean postDelayed(Runnable runnable, long delayMillis) {
        if (runnable == null) return false;
        if (delayMillis <= 0) {
            runnable.run();
            return true;
        }
        Thread thread = new Thread(() -> {
            try {
                Thread.sleep(delayMillis);
            } catch (InterruptedException ignored) {
            }
            runnable.run();
        }, "android-handler");
        thread.setDaemon(true);
        thread.start();
        return true;
    }

    public void removeCallbacks(Runnable runnable) {
    }

    public void removeCallbacksAndMessages(Object token) {
    }
}
