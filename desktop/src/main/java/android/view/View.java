package android.view;

import android.content.Context;
import android.graphics.drawable.Drawable;

/**
 * View 桩：桌面端把 jar 建的 Android View 树**原样保留**，由 Compose 侧渲染
 * （见 {@link UiBridge} 与桌面端的 AndroidDialogHost）。
 *
 * 只实现配置中心真正用到的属性：文本、颜色、内边距、背景、点击回调、布局参数。
 * 任何 setter 都调 {@link UiBridge#invalidate()}，让宿主知道需要重画。
 */
public class View implements ViewParent {

    public static final int NO_ID = -1;

    public static final int VISIBLE = 0x00000000;
    public static final int INVISIBLE = 0x00000004;
    public static final int GONE = 0x00000008;

    public static final int FOCUSABLE = 0x00000001;
    public static final int NOT_FOCUSABLE = 0x00000000;

    private final Context context;

    private ViewParent parent;
    private int id = NO_ID;
    private Object tag;
    private int visibility = VISIBLE;
    private boolean enabled = true;
    private boolean focusable;
    private boolean focusableInTouchMode;
    private boolean clickable;
    private ViewTreeObserver viewTreeObserver;
    private int paddingLeft;
    private int paddingTop;
    private int paddingRight;
    private int paddingBottom;
    private int backgroundColor;
    private boolean backgroundSpecified;
    private Drawable background;
    private float alpha = 1f;
    private CharSequence contentDescription;
    private ViewGroup.LayoutParams layoutParams;
    private int minimumWidth;
    private int minimumHeight;

    private OnClickListener onClickListener;
    private OnLongClickListener onLongClickListener;
    private OnFocusChangeListener onFocusChangeListener;
    private OnKeyListener onKeyListener;

    public View(Context context) {
        this.context = context;
    }

    public Context getContext() {
        return context;
    }

    @Override
    public ViewParent getParent() {
        return parent;
    }

    void assignParent(ViewParent newParent) {
        parent = newParent;
    }

    public int getId() {
        return id;
    }

    public void setId(int id) {
        this.id = id;
    }

    public Object getTag() {
        return tag;
    }

    public void setTag(Object tag) {
        this.tag = tag;
    }

    public int getVisibility() {
        return visibility;
    }

    public void setVisibility(int visibility) {
        this.visibility = visibility;
        UiBridge.invalidate();
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
        UiBridge.invalidate();
    }

    public boolean isFocusable() {
        return focusable;
    }

    public void setFocusable(boolean focusable) {
        this.focusable = focusable;
    }

    public boolean isClickable() {
        return clickable;
    }

    public void setClickable(boolean clickable) {
        this.clickable = clickable;
    }

    public boolean requestFocus() {
        return false;
    }

    public void setOnClickListener(OnClickListener listener) {
        this.onClickListener = listener;
    }

    public boolean performClick() {
        if (onClickListener == null) return false;
        onClickListener.onClick(this);
        return true;
    }

    public void setOnLongClickListener(OnLongClickListener listener) {
        this.onLongClickListener = listener;
    }

    public boolean performLongClick() {
        if (onLongClickListener == null) return false;
        return onLongClickListener.onLongClick(this);
    }

    public void setOnFocusChangeListener(OnFocusChangeListener listener) {
        this.onFocusChangeListener = listener;
    }

    public void setOnKeyListener(OnKeyListener listener) {
        this.onKeyListener = listener;
    }

    public OnClickListener getOnClickListener() {
        return onClickListener;
    }

    public void setPadding(int left, int top, int right, int bottom) {
        this.paddingLeft = left;
        this.paddingTop = top;
        this.paddingRight = right;
        this.paddingBottom = bottom;
        UiBridge.invalidate();
    }

    public int getPaddingLeft() {
        return paddingLeft;
    }

    public int getPaddingTop() {
        return paddingTop;
    }

    public int getPaddingRight() {
        return paddingRight;
    }

    public int getPaddingBottom() {
        return paddingBottom;
    }

    public void setBackgroundColor(int color) {
        this.backgroundColor = color;
        this.backgroundSpecified = true;
        this.background = null;
        UiBridge.invalidate();
    }

    public void setBackground(Drawable drawable) {
        this.background = drawable;
        this.backgroundSpecified = drawable != null;
        UiBridge.invalidate();
    }

    public void setBackgroundResource(int resId) {
        UiBridge.invalidate();
    }

    public Drawable getBackground() {
        return background;
    }

    /** 渲染器读：没显式设置背景时返回 false。 */
    public boolean hasBackgroundColor() {
        return backgroundSpecified && background == null;
    }

    public int getBackgroundColorValue() {
        return backgroundColor;
    }

    public float getAlpha() {
        return alpha;
    }

    public void setAlpha(float alpha) {
        this.alpha = alpha;
    }

    public CharSequence getContentDescription() {
        return contentDescription;
    }

    public void setContentDescription(CharSequence description) {
        this.contentDescription = description;
    }

    public ViewGroup.LayoutParams getLayoutParams() {
        return layoutParams;
    }

    public void setLayoutParams(ViewGroup.LayoutParams params) {
        this.layoutParams = params;
        UiBridge.invalidate();
    }

    public void setMinimumWidth(int width) {
        this.minimumWidth = width;
    }

    public int getMinimumWidth() {
        return minimumWidth;
    }

    public void setMinimumHeight(int height) {
        this.minimumHeight = height;
    }

    public int getMinimumHeight() {
        return minimumHeight;
    }

    public boolean post(Runnable action) {
        if (action == null) return false;
        return new android.os.Handler(android.os.Looper.getMainLooper()).post(action);
    }

    public boolean postDelayed(Runnable action, long delayMillis) {
        if (action == null) return false;
        return new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(action, delayMillis);
    }

    public void requestLayout() {
    }

    public void invalidate() {
        UiBridge.invalidate();
    }

    public int getMeasuredWidth() {
        return 0;
    }

    public int getMeasuredHeight() {
        return 0;
    }

    public int getWidth() {
        return 0;
    }

    public int getHeight() {
        return 0;
    }

    public int getLeft() {
        return 0;
    }

    public int getTop() {
        return 0;
    }

    /** 桌面端没有真正的布局过程，布局监听由 ViewTreeObserver 立即/异步回调兜底。 */
    public ViewTreeObserver getViewTreeObserver() {
        if (viewTreeObserver == null) viewTreeObserver = new ViewTreeObserver();
        return viewTreeObserver;
    }

    /** 软键盘令牌：桌面端由系统窗口管键盘，这里返回 null，jar 的 IME 调用都是空操作。 */
    public android.os.IBinder getWindowToken() {
        return null;
    }

    public android.content.res.Resources getResources() {
        return context == null ? null : context.getResources();
    }

    public boolean isFocusableInTouchMode() {
        return focusableInTouchMode;
    }

    public void setFocusableInTouchMode(boolean focusableInTouchMode) {
        this.focusableInTouchMode = focusableInTouchMode;
    }

    public void setHorizontalScrollBarEnabled(boolean enabled) {
    }

    public void destroyDrawingCache() {
    }

    public View findViewWithTag(Object tag) {
        if (tag != null && tag.equals(this.tag)) return this;
        return null;
    }

    public void setSoundEffectsEnabled(boolean enabled) {
    }

    public void setClipToOutline(boolean clip) {
    }

    public void setSelected(boolean selected) {
    }

    public interface OnClickListener {
        void onClick(View v);
    }

    public interface OnLongClickListener {
        boolean onLongClick(View v);
    }

    public interface OnFocusChangeListener {
        void onFocusChange(View v, boolean hasFocus);
    }

    public interface OnKeyListener {
        boolean onKey(View v, int keyCode, KeyEvent event);
    }
}
