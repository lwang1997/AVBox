package android.view;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * ViewTreeObserver 桩：桌面端没有真实布局流程。
 *
 * jar（`merge/Z/c` 悬浮球）注册的 OnGlobalLayoutListener 用来等「控件量出真实宽高」。
 * 桌面端没有测量过程，注册后异步回调一次，让 jar 的后续逻辑照常跑完；
 * 回调投到 {@link UiBridge#dispatch}，不会重入调用方栈。
 */
public class ViewTreeObserver {

    private final List<OnGlobalLayoutListener> listeners = new CopyOnWriteArrayList<>();

    public void addOnGlobalLayoutListener(OnGlobalLayoutListener listener) {
        if (listener == null || listeners.contains(listener)) return;
        listeners.add(listener);
        UiBridge.dispatch(() -> {
            if (!listeners.contains(listener)) return;
            try {
                listener.onGlobalLayout();
            } catch (Throwable throwable) {
                com.github.avbox.osc.util.AppLog.e("OnGlobalLayoutListener failed: " + throwable);
            }
        });
    }

    public void removeOnGlobalLayoutListener(OnGlobalLayoutListener listener) {
        listeners.remove(listener);
    }

    public void dispatchOnGlobalLayout() {
        for (OnGlobalLayoutListener listener : listeners) {
            try {
                listener.onGlobalLayout();
            } catch (Throwable throwable) {
                com.github.avbox.osc.util.AppLog.e("OnGlobalLayoutListener failed: " + throwable);
            }
        }
    }

    public interface OnGlobalLayoutListener {
        void onGlobalLayout();
    }
}
