package android.widget;

/** Adapter 桩：只保留列表渲染需要的方法。 */
public interface Adapter {

    int getCount();

    Object getItem(int position);

    long getItemId(int position);

    android.view.View getView(int position, android.view.View convertView, android.view.ViewGroup parent);

    int getViewTypeCount();

    int getItemViewType(int position);

    boolean hasStableIds();

    boolean isEmpty();

    void registerDataSetObserver(Object observer);

    void unregisterDataSetObserver(Object observer);
}
