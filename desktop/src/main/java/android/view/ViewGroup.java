package android.view;

import android.content.Context;

import java.util.ArrayList;
import java.util.List;

/** ViewGroup 桩：保留子 View 顺序与布局参数，交给 Compose 渲染。 */
public class ViewGroup extends View {

    private final List<View> children = new ArrayList<>();

    private int descendantFocusability;

    public ViewGroup(Context context) {
        super(context);
    }

    public void addView(View child) {
        addView(child, null);
    }

    public void addView(View child, int width, int height) {
        addView(child, new LayoutParams(width, height));
    }

    /** 对应 Android 的 addView(child, index)。 */
    public void addView(View child, int index) {
        addView(child, index, null);
    }

    public void addView(View child, LayoutParams params) {
        addView(child, -1, params);
    }

    public void addView(View child, int index, LayoutParams params) {
        if (child == null) return;
        child.assignParent(this);
        if (params != null) child.setLayoutParams(params);
        if (index < 0 || index >= children.size()) {
            children.add(child);
        } else {
            children.add(index, child);
        }
        UiBridge.invalidate();
    }

    public void removeAllViews() {
        for (View child : children) child.assignParent(null);
        children.clear();
        UiBridge.invalidate();
    }

    public void removeView(View view) {
        if (children.remove(view)) {
            view.assignParent(null);
            UiBridge.invalidate();
        }
    }

    public int getChildCount() {
        return children.size();
    }

    public View getChildAt(int index) {
        if (index < 0 || index >= children.size()) return null;
        return children.get(index);
    }

    public View findViewById(int id) {
        if (id == NO_ID) return null;
        if (getId() == id) return this;
        for (View child : children) {
            if (child.getId() == id) return child;
            if (child instanceof ViewGroup) {
                View found = ((ViewGroup) child).findViewById(id);
                if (found != null) return found;
            }
        }
        return null;
    }

    public int getDescendantFocusability() {
        return descendantFocusability;
    }

    @Override
    public View findViewWithTag(Object tag) {
        if (tag != null && tag.equals(getTag())) return this;
        for (View child : children) {
            View found;
            if (child instanceof ViewGroup) {
                found = ((ViewGroup) child).findViewWithTag(tag);
            } else {
                found = tag != null && tag.equals(child.getTag()) ? child : null;
            }
            if (found != null) return found;
        }
        return null;
    }
    public void setDescendantFocusability(int focusability) {
        this.descendantFocusability = focusability;
    }

    protected LayoutParams generateDefaultLayoutParams() {
        return new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
    }

    public static class LayoutParams {
        public static final int MATCH_PARENT = -1;
        public static final int FILL_PARENT = -1;
        public static final int WRAP_CONTENT = -2;

        public int width;
        public int height;

        public LayoutParams(int width, int height) {
            this.width = width;
            this.height = height;
        }

        public LayoutParams(LayoutParams source) {
            if (source != null) {
                this.width = source.width;
                this.height = source.height;
            }
        }
    }

    public static class MarginLayoutParams extends LayoutParams {
        public int leftMargin;
        public int topMargin;
        public int rightMargin;
        public int bottomMargin;

        public MarginLayoutParams(int width, int height) {
            super(width, height);
        }

        public MarginLayoutParams(MarginLayoutParams source) {
            super(source);
            if (source != null) {
                this.leftMargin = source.leftMargin;
                this.topMargin = source.topMargin;
                this.rightMargin = source.rightMargin;
                this.bottomMargin = source.bottomMargin;
            }
        }

        public MarginLayoutParams(LayoutParams source) {
            super(source);
        }

        public void setMargins(int left, int top, int right, int bottom) {
            this.leftMargin = left;
            this.topMargin = top;
            this.rightMargin = right;
            this.bottomMargin = bottom;
        }
    }
}
