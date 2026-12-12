package android.view;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Android UI → 桌面 Compose 的桥。
 *
 * jar 里的配置中心是「Android View 树 + AlertDialog」，桌面端把这套控件桩成真实的
 * 对象树（见 {@link View} / {@link android.widget.TextView} 等），由桌面侧注册一个
 * {@link Host} 用 Compose 画出来：
 *
 * <ul>
 *   <li>{@link #notifyShow} / {@link #notifyDismiss}：Dialog.show()/dismiss() 时通知宿主；</li>
 *   <li>{@link #invalidate}：任何控件属性变化（setText/换图/换背景）后通知宿主重画；</li>
 *   <li>{@link #dispatch}：用户点击回调统一投到单线程，避免 jar 的阻塞逻辑卡住 UI 线程。</li>
 * </ul>
 *
 * 没有注册宿主时（探针、单测）也不会崩：弹窗对象照常记录在 {@link #shownDialogs()}。
 */
public final class UiBridge {

    public interface Host {
        void onShow(Object dialog);

        void onDismiss(Object dialog);

        void onInvalidate();
    }

    private static volatile Host host;

    private static final List<Object> SHOWN = new CopyOnWriteArrayList<>();

    /** jar 的按钮/列表回调可能同步做网络请求，不能在 Compose 线程上跑。 */
    private static final ExecutorService DISPATCHER = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "android-ui-dispatch");
        thread.setDaemon(true);
        return thread;
    });

    private UiBridge() {
    }

    public static void setHost(Host newHost) {
        host = newHost;
        Host current = newHost;
        if (current != null) current.onInvalidate();
    }

    public static List<Object> shownDialogs() {
        return new ArrayList<>(SHOWN);
    }

    public static void notifyShow(Object dialog) {
        if (dialog == null) return;
        if (!SHOWN.contains(dialog)) SHOWN.add(dialog);
        Host current = host;
        if (current != null) current.onShow(dialog);
    }

    public static void notifyDismiss(Object dialog) {
        if (dialog == null) return;
        // jar 的扫码登录会反复重建「同一个」二维码弹窗（旧实例不一定自己 dismiss）。
        // 关掉最上面那个时把更早的一并清掉，避免旧二维码在关闭后「复活」。
        int index = SHOWN.indexOf(dialog);
        if (index > 0) {
            SHOWN.subList(0, index).clear();
        }
        SHOWN.remove(dialog);
        Host current = host;
        if (current != null) current.onDismiss(dialog);
    }

    public static void invalidate() {
        Host current = host;
        if (current != null) current.onInvalidate();
    }

    public static void dispatch(Runnable task) {
        if (task == null) return;
        DISPATCHER.execute(task);
    }
}
