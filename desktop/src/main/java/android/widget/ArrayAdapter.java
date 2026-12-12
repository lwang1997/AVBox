package android.widget;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;

import java.util.ArrayList;
import java.util.List;

/**
 * ArrayAdapter 桩：jar 的 `G$ArrowAdapter` 继承它并覆写 `getView`，
 * 所以这里的 getView 只需能返回 convertView（Compose 渲染器每次传入 null 新建）。
 */
public class ArrayAdapter<T> extends BaseAdapter {

    private final Context context;
    private final List<T> items = new ArrayList<>();
    private final int resource;

    public ArrayAdapter(Context context, int resource) {
        this.context = context;
        this.resource = resource;
    }

    public ArrayAdapter(Context context, int resource, int textViewResourceId) {
        this.context = context;
        this.resource = resource;
    }

    public ArrayAdapter(Context context, int resource, List<T> objects) {
        this.context = context;
        this.resource = resource;
        if (objects != null) items.addAll(objects);
    }

    public ArrayAdapter(Context context, int resource, int textViewResourceId, List<T> objects) {
        this(context, resource, objects);
    }

    public ArrayAdapter(Context context, T[] objects) {
        this.context = context;
        this.resource = 0;
        if (objects != null) {
            for (T item : objects) items.add(item);
        }
    }

    public Context getContext() {
        return context;
    }

    @Override
    public int getCount() {
        return items.size();
    }

    @Override
    public T getItem(int position) {
        return position >= 0 && position < items.size() ? items.get(position) : null;
    }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        return convertView;
    }

    public void add(T object) {
        items.add(object);
        notifyDataSetChanged();
    }

    public void addAll(List<T> objects) {
        if (objects != null) items.addAll(objects);
        notifyDataSetChanged();
    }

    public void insert(T object, int index) {
        items.add(index, object);
        notifyDataSetChanged();
    }

    public void remove(T object) {
        items.remove(object);
        notifyDataSetChanged();
    }

    public void clear() {
        items.clear();
        notifyDataSetChanged();
    }

    public void setNotifyOnChange(boolean notifyOnChange) {
    }

    public int getPosition(T item) {
        return items.indexOf(item);
    }

    public int getResource() {
        return resource;
    }
}
