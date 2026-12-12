package android.widget;

import android.content.Context;

/**
 * ListView 桩：配置中心的弹窗列表（含「云盘排序」用的 ArrowAdapter）都挂在这里。
 *
 * 桌面端由 Compose 逐项调 `adapter.getView()` 渲染；`getChildCount()` 恒为 0，
 * jar 里的焦点恢复逻辑因此安全空转。
 */
public class ListView extends AbsListView {

    private int selection;
    private boolean itemsCanFocus;

    public ListView(Context context) {
        super(context);
    }

    public void setSelection(int position) {
        this.selection = position;
    }

    public int getSelectedItemPosition() {
        return selection;
    }

    /** 单选列表里返回当前勾选项；桌面端没有真实勾选状态，用当前选中项代替。 */
    public int getCheckedItemPosition() {
        return selection;
    }

    public void setDivider(android.graphics.drawable.Drawable divider) {
    }

    public void setItemsCanFocus(boolean canFocus) {
        this.itemsCanFocus = canFocus;
    }

    public boolean getItemsCanFocus() {
        return itemsCanFocus;
    }

    public int getFirstVisiblePosition() {
        return 0;
    }

    public int getLastVisiblePosition() {
        return 0;
    }

    @Override
    public int getChildCount() {
        return 0;
    }

    @Override
    public android.view.View getChildAt(int index) {
        return null;
    }

    public void setOnItemClickListener(AdapterView.OnItemClickListener listener) {
    }

    public void setDividerHeight(int height) {
    }

    public void setSelector(int resId) {
    }
}
