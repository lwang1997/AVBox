package android.widget;

import android.view.View;
import android.view.ViewGroup;

/** BaseAdapter 桩：jar 的 ArrowAdapter 直接继承它，方法语义按 Android 默认实现。 */
public abstract class BaseAdapter implements ListAdapter {

    @Override
    public int getViewTypeCount() {
        return 1;
    }

    @Override
    public int getItemViewType(int position) {
        return 0;
    }

    @Override
    public boolean hasStableIds() {
        return false;
    }

    @Override
    public boolean isEmpty() {
        return getCount() == 0;
    }

    @Override
    public long getItemId(int position) {
        return position;
    }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        return convertView;
    }

    @Override
    public void registerDataSetObserver(Object observer) {
    }

    @Override
    public void unregisterDataSetObserver(Object observer) {
    }

    public void notifyDataSetChanged() {
        android.view.UiBridge.invalidate();
    }

    public void notifyDataSetInvalidated() {
        android.view.UiBridge.invalidate();
    }
}
