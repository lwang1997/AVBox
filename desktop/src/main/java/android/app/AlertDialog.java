package android.app;

import android.content.Context;
import android.content.DialogInterface;
import android.view.UiBridge;
import android.view.View;
import android.widget.Button;
import android.widget.ListAdapter;
import android.widget.ListView;

/**
 * AlertDialog 桩：完整记录 Builder 收集到的标题/列表/自定义 View/按钮，
 * 由桌面 Compose 宿主渲染；用户点击后回调 jar 自己的 listener。
 *
 * 交互语义按 Android：
 *  - 普通列表（setItems）点一项：回调后关闭；
 *  - 单选（setSingleChoiceItems）：回调后关闭；
 *  - 多选（setMultiChoiceItems）：只翻转勾选状态，不关闭；
 *  - 按钮（正/负/中立）：回调后关闭。
 */
public class AlertDialog extends Dialog {

    public static final int BUTTON_POSITIVE = -1;
    public static final int BUTTON_NEGATIVE = -2;
    public static final int BUTTON_NEUTRAL = -3;
    public static final int BUTTON1 = -1;
    public static final int BUTTON2 = -2;
    public static final int BUTTON3 = -3;

    private final ListView listView;

    private CharSequence titleText;
    private View customTitleView;
    private CharSequence messageText;

    private CharSequence[] items;
    private boolean[] checkedFlags;
    private int checkedItem = -1;
    private boolean singleChoice;
    private boolean multiChoice;

    private ListAdapter listAdapter;
    private DialogInterface.OnClickListener itemListener;
    private DialogInterface.OnMultiChoiceClickListener multiListener;

    private View contentView;

    private final CharSequence[] buttonTexts = new CharSequence[3];
    private final DialogInterface.OnClickListener[] buttonListeners = new DialogInterface.OnClickListener[3];
    private final Button[] buttonViews = new Button[3];

    AlertDialog(Context context) {
        super(context);
        this.listView = new ListView(context);
    }

    private static int index(int which) {
        if (which == BUTTON_POSITIVE) return 0;
        if (which == BUTTON_NEGATIVE) return 1;
        return 2;
    }

    // ------------------------------------------------------------------ 状态

    public void setTitleText(CharSequence text) {
        this.titleText = text;
        UiBridge.invalidate();
    }

    public void setCustomTitleView(View view) {
        this.customTitleView = view;
        UiBridge.invalidate();
    }

    public void setMessageText(CharSequence text) {
        this.messageText = text;
        UiBridge.invalidate();
    }

    public void setContentItems(CharSequence[] items, DialogInterface.OnClickListener listener) {
        this.items = items;
        this.itemListener = listener;
        UiBridge.invalidate();
    }

    public void setSingleChoiceItems(CharSequence[] items, int checkedItem, DialogInterface.OnClickListener listener) {
        this.items = items;
        this.checkedItem = checkedItem;
        this.itemListener = listener;
        this.singleChoice = true;
        this.multiChoice = false;
        UiBridge.invalidate();
    }

    public void setMultiChoiceItems(CharSequence[] items, boolean[] checked, DialogInterface.OnMultiChoiceClickListener listener) {
        this.items = items;
        this.checkedFlags = checked == null ? new boolean[items == null ? 0 : items.length] : checked;
        this.multiListener = listener;
        this.multiChoice = true;
        this.singleChoice = false;
        UiBridge.invalidate();
    }

    public void setAdapterInternal(ListAdapter adapter, DialogInterface.OnClickListener listener) {
        this.listAdapter = adapter;
        this.itemListener = listener;
        this.listView.setAdapter(adapter);
        UiBridge.invalidate();
    }

    public void setContentViewInternal(View view) {
        this.contentView = view;
        UiBridge.invalidate();
    }

    public void setButtonInternal(int which, CharSequence text, DialogInterface.OnClickListener listener) {
        int index = index(which);
        buttonTexts[index] = text;
        buttonListeners[index] = listener;
        UiBridge.invalidate();
    }

    // ------------------------------------------------------------ 渲染器读取

    public CharSequence getTitleText() {
        return titleText;
    }

    public View getCustomTitleView() {
        return customTitleView;
    }

    public CharSequence getMessageText() {
        return messageText;
    }

    public CharSequence[] getContentItems() {
        return items;
    }

    public boolean isSingleChoice() {
        return singleChoice;
    }

    public boolean isMultiChoice() {
        return multiChoice;
    }

    public boolean[] getCheckedFlags() {
        return checkedFlags;
    }

    public int getCheckedItem() {
        return checkedItem;
    }

    public ListAdapter getListAdapter() {
        return listAdapter;
    }

    public View getDialogContentView() {
        return contentView;
    }

    public CharSequence getButtonText(int which) {
        return buttonTexts[index(which)];
    }

    public boolean hasButtonListener(int which) {
        return buttonListeners[index(which)] != null;
    }

    public ListView getListView() {
        return listView;
    }

    public Button getButton(int which) {
        int index = index(which);
        if (buttonViews[index] == null) {
            buttonViews[index] = new Button(getContext());
        }
        return buttonViews[index];
    }

    // ------------------------------------------------------------ 用户操作

    /** 用户点了列表第 position 项：按 Android 语义分派给 jar 的 listener。 */
    public void performItemClick(int position) {
        try {
            if (multiChoice) {
                if (checkedFlags == null || position < 0 || position >= checkedFlags.length) return;
                checkedFlags[position] = !checkedFlags[position];
                if (multiListener != null) multiListener.onClick(this, position, checkedFlags[position]);
                UiBridge.invalidate();
                return;
            }
            if (position >= 0) this.checkedItem = position;
            if (itemListener != null) itemListener.onClick(this, position);
            if (isShowing()) dismiss();
        } catch (Throwable throwable) {
            com.github.avbox.osc.util.AppLog.e("AlertDialog item click failed: " + throwable);
        }
    }

    /** 用户点了按钮：回调 jar 的 listener 后关闭（与 Android 一致）。 */
    public void performButtonClick(int which) {
        try {
            DialogInterface.OnClickListener listener = buttonListeners[index(which)];
            if (listener != null) {
                listener.onClick(this, which);
            } else {
                // jar 也可能只对 getButton() 返回的按钮设 OnClickListener（如扫码页的「刷新」）
                getButton(which).performClick();
            }
            if (isShowing()) dismiss();
        } catch (Throwable throwable) {
            com.github.avbox.osc.util.AppLog.e("AlertDialog button click failed: " + throwable);
        }
    }

    public void setButton(int which, CharSequence text, DialogInterface.OnClickListener listener) {
        setButtonInternal(which, text, listener);
    }

    /** AlertDialog.Builder：收集配置后 show()/create()。 */
    public static class Builder {

        private final Context context;
        private final AlertDialog dialog;

        public Builder(Context context) {
            this.context = context;
            this.dialog = new AlertDialog(context);
        }

        public Context getContext() {
            return context;
        }

        public Builder setTitle(CharSequence title) {
            dialog.setTitleText(title);
            return this;
        }

        public Builder setTitle(int titleRes) {
            return this;
        }

        public Builder setCustomTitle(View view) {
            dialog.setCustomTitleView(view);
            return this;
        }

        public Builder setMessage(CharSequence message) {
            dialog.setMessageText(message);
            return this;
        }

        public Builder setIcon(int resId) {
            return this;
        }

        public Builder setIcon(android.graphics.drawable.Drawable icon) {
            return this;
        }

        public Builder setView(View view) {
            dialog.setContentViewInternal(view);
            return this;
        }

        public Builder setCancelable(boolean cancelable) {
            dialog.setCancelable(cancelable);
            return this;
        }

        public Builder setAdapter(ListAdapter adapter, DialogInterface.OnClickListener listener) {
            dialog.setAdapterInternal(adapter, listener);
            return this;
        }

        public Builder setItems(CharSequence[] items, DialogInterface.OnClickListener listener) {
            dialog.setContentItems(items, listener);
            return this;
        }

        public Builder setItems(int itemsRes, DialogInterface.OnClickListener listener) {
            return this;
        }

        public Builder setSingleChoiceItems(CharSequence[] items, int checkedItem, DialogInterface.OnClickListener listener) {
            dialog.setSingleChoiceItems(items, checkedItem, listener);
            return this;
        }

        public Builder setMultiChoiceItems(CharSequence[] items, boolean[] checked, DialogInterface.OnMultiChoiceClickListener listener) {
            dialog.setMultiChoiceItems(items, checked, listener);
            return this;
        }

        public Builder setPositiveButton(CharSequence text, DialogInterface.OnClickListener listener) {
            dialog.setButtonInternal(BUTTON_POSITIVE, text, listener);
            return this;
        }

        public Builder setPositiveButton(int textRes, DialogInterface.OnClickListener listener) {
            return this;
        }

        public Builder setNegativeButton(CharSequence text, DialogInterface.OnClickListener listener) {
            dialog.setButtonInternal(BUTTON_NEGATIVE, text, listener);
            return this;
        }

        public Builder setNegativeButton(int textRes, DialogInterface.OnClickListener listener) {
            return this;
        }

        public Builder setNeutralButton(CharSequence text, DialogInterface.OnClickListener listener) {
            dialog.setButtonInternal(BUTTON_NEUTRAL, text, listener);
            return this;
        }

        public Builder setNeutralButton(int textRes, DialogInterface.OnClickListener listener) {
            return this;
        }

        public Builder setOnCancelListener(DialogInterface.OnCancelListener listener) {
            dialog.setOnCancelListener(listener);
            return this;
        }

        public Builder setOnDismissListener(DialogInterface.OnDismissListener listener) {
            dialog.setOnDismissListener(listener);
            return this;
        }

        public AlertDialog create() {
            return dialog;
        }

        public AlertDialog show() {
            dialog.show();
            return dialog;
        }
    }
}
