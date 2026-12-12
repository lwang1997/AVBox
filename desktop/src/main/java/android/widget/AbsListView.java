package android.widget;

import android.content.Context;
import android.view.ViewGroup;

/** AbsListView 桩：只保留 Adapter 挂载点与 LayoutParams。 */
public class AbsListView extends ViewGroup {

    private ListAdapter adapter;

    public AbsListView(Context context) {
        super(context);
    }

    public ListAdapter getAdapter() {
        return adapter;
    }

    public void setAdapter(ListAdapter adapter) {
        this.adapter = adapter;
        android.view.UiBridge.invalidate();
    }

    public static class LayoutParams extends ViewGroup.LayoutParams {
        public LayoutParams(int width, int height) {
            super(width, height);
        }

        public LayoutParams(ViewGroup.LayoutParams source) {
            super(source);
        }
    }
}
