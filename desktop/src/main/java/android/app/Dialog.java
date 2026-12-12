package android.app;

import android.content.Context;
import android.content.DialogInterface;
import android.view.UiBridge;
import android.view.View;
import android.view.Window;

/**
 * Dialog 桩：把 show/dismiss 交给 {@link UiBridge}，由桌面 Compose 宿主真正画出来。
 *
 * jar 的配置中心全部交互（单选画质、清除凭证、网盘扫码登录…）都走这里，
 * 所以它不是空实现：状态、监听器、取消语义都按 Android 的默认行为来。
 */
public class Dialog implements DialogInterface {

    private final Context context;
    private final Window window = new Window();

    private boolean showing;
    private boolean cancelable = true;
    private boolean canceledOnTouchOutside = true;
    private CharSequence title;
    private View contentView;

    private OnCancelListener onCancelListener;
    private OnDismissListener onDismissListener;

    protected Dialog(Context context) {
        this.context = context;
    }

    public Context getContext() {
        return context;
    }

    public Window getWindow() {
        return window;
    }

    public boolean isShowing() {
        return showing;
    }

    public void show() {
        if (showing) return;
        showing = true;
        UiBridge.notifyShow(this);
    }

    @Override
    public void dismiss() {
        if (!showing) return;
        showing = false;
        UiBridge.notifyDismiss(this);
        OnDismissListener listener = onDismissListener;
        if (listener != null) listener.onDismiss(this);
    }

    @Override
    public void cancel() {
        OnCancelListener listener = onCancelListener;
        if (listener != null) listener.onCancel(this);
        dismiss();
    }

    public void setOnCancelListener(OnCancelListener listener) {
        this.onCancelListener = listener;
    }

    public void setOnDismissListener(OnDismissListener listener) {
        this.onDismissListener = listener;
    }

    public void setCanceledOnTouchOutside(boolean cancel) {
        this.canceledOnTouchOutside = cancel;
    }

    public boolean isCanceledOnTouchOutside() {
        return canceledOnTouchOutside;
    }

    public void setCancelable(boolean flag) {
        this.cancelable = flag;
    }

    public boolean isCancelable() {
        return cancelable;
    }

    public void setTitle(CharSequence title) {
        this.title = title;
        UiBridge.invalidate();
    }

    public CharSequence getTitle() {
        return title;
    }

    public void setContentView(View view) {
        this.contentView = view;
        UiBridge.invalidate();
    }

    public View getContentView() {
        return contentView;
    }
}
