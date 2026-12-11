package android.content;

/**
 * DialogInterface 桩。
 *
 * 只提供接口与监听器类型：jar 里 `DialogInterface` 常作为字段/参数类型出现（`dismiss()` 20 处引用），
 * 光有类型就能避免 NoClassDefFoundError。真正的 AlertDialog 弹窗桌面端不做（需要用户点选，
 * 桩成空实现只会让 spider 卡住或拿空结果），见 DesktopJarSpiderLoader 的说明。
 */
public interface DialogInterface {
    int BUTTON_POSITIVE = -1;
    int BUTTON_NEGATIVE = -2;
    int BUTTON_NEUTRAL = -3;

    void cancel();

    void dismiss();

    interface OnCancelListener {
        void onCancel(DialogInterface dialog);
    }

    interface OnDismissListener {
        void onDismiss(DialogInterface dialog);
    }

    interface OnClickListener {
        void onClick(DialogInterface dialog, int which);
    }

    interface OnMultiChoiceClickListener {
        void onClick(DialogInterface dialog, int which, boolean isChecked);
    }

    interface OnShowListener {
        void onShow(DialogInterface dialog);
    }
}
