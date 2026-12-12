package android.widget;

import android.content.Context;
import android.graphics.Typeface;
import android.text.Editable;
import android.text.SimpleEditable;
import android.view.UiBridge;
import android.view.View;

/**
 * TextView 桩：保存文案/字号/颜色/对齐/字体粗细，由 Compose 渲染。
 *
 * 文本内部就是 {@link SimpleEditable}，这样 {@link EditText#getText()} 能直接
 * 返回同一个可变对象，用户输入写回去后 jar 读到的就是最新值。
 */
public class TextView extends View {

    protected final SimpleEditable text = new SimpleEditable();

    private CharSequence hint = "";
    private int hintTextColor;
    private float textSize = 14f;
    private int textColor;
    private boolean hasTextColor;
    private int gravity;
    private Typeface typeface;
    private boolean bold;
    private float lineSpacingExtra;
    private float lineSpacingMultiplier = 1f;
    private int inputType;
    private android.text.TextUtils.TruncateAt ellipsize;
    private boolean allCaps;
    private int imeOptions;
    private OnEditorActionListener onEditorActionListener;

    public TextView(Context context) {
        super(context);
    }

    public CharSequence getText() {
        return text;
    }

    public void setText(CharSequence value) {
        text.setText(value);
        UiBridge.invalidate();
    }

    public void setText(int resId) {
        UiBridge.invalidate();
    }

    public void append(CharSequence value) {
        text.append(value);
        UiBridge.invalidate();
    }

    public int length() {
        return text.length();
    }

    public CharSequence getHint() {
        return hint;
    }

    public void setHint(CharSequence value) {
        this.hint = value == null ? "" : value;
        UiBridge.invalidate();
    }

    public void setHint(int resId) {
    }

    public int getHintTextColor() {
        return hintTextColor;
    }

    public void setHintTextColor(int color) {
        this.hintTextColor = color;
        UiBridge.invalidate();
    }

    public float getTextSize() {
        return textSize;
    }

    public void setTextSize(float size) {
        this.textSize = size;
        UiBridge.invalidate();
    }

    public void setTextSize(int unit, float size) {
        this.textSize = size;
        UiBridge.invalidate();
    }

    public int getTextColorValue() {
        return textColor;
    }

    public boolean hasTextColor() {
        return hasTextColor;
    }

    public void setTextColor(int color) {
        this.textColor = color;
        this.hasTextColor = true;
        UiBridge.invalidate();
    }

    public int getCurrentTextColor() {
        return textColor;
    }

    public android.content.res.ColorStateList getTextColors() {
        return android.content.res.ColorStateList.valueOf(hasTextColor ? textColor : 0xFF000000);
    }

    public void setTextColor(android.content.res.ColorStateList colors) {
        if (colors == null) return;
        setTextColor(colors.getDefaultColor());
    }

    public android.text.TextUtils.TruncateAt getEllipsize() {
        return ellipsize;
    }

    public void setEllipsize(android.text.TextUtils.TruncateAt where) {
        this.ellipsize = where;
        UiBridge.invalidate();
    }

    public boolean isAllCaps() {
        return allCaps;
    }

    public void setAllCaps(boolean allCaps) {
        this.allCaps = allCaps;
        UiBridge.invalidate();
    }

    public int getImeOptions() {
        return imeOptions;
    }

    public void setImeOptions(int imeOptions) {
        this.imeOptions = imeOptions;
    }

    public void setShadowLayer(float radius, float dx, float dy, int color) {
    }

    public void setOnEditorActionListener(OnEditorActionListener listener) {
        this.onEditorActionListener = listener;
    }

    public OnEditorActionListener getOnEditorActionListener() {
        return onEditorActionListener;
    }

    /** 用户按下软键盘的「搜索/完成」键：回调 jar 自己的 listener（true 表示已消费）。 */
    public boolean performEditorAction(int actionId) {
        if (onEditorActionListener == null) return false;
        return onEditorActionListener.onEditorAction(this, actionId, null);
    }

    public int getGravity() {
        return gravity;
    }

    public void setGravity(int gravity) {
        this.gravity = gravity;
        UiBridge.invalidate();
    }

    public Typeface getTypeface() {
        return typeface;
    }

    public void setTypeface(Typeface typeface) {
        this.typeface = typeface;
        this.bold = typeface != null && typeface.isBold();
        UiBridge.invalidate();
    }

    public void setTypeface(Typeface typeface, int style) {
        this.typeface = typeface;
        this.bold = style == Typeface.BOLD || style == Typeface.BOLD_ITALIC ||
                (typeface != null && typeface.isBold());
        UiBridge.invalidate();
    }

    public boolean isBold() {
        return bold;
    }

    public float getLineSpacingExtra() {
        return lineSpacingExtra;
    }

    public float getLineSpacingMultiplier() {
        return lineSpacingMultiplier;
    }

    public void setLineSpacing(float add, float mult) {
        this.lineSpacingExtra = add;
        this.lineSpacingMultiplier = mult;
    }

    public int getInputTypeValue() {
        return inputType;
    }

    public void setInputType(int type) {
        this.inputType = type;
    }

    public void setSingleLine(boolean singleLine) {
    }

    public void setSingleLine() {
    }

    public void setMaxLines(int maxLines) {
    }

    /** 供渲染器读：统一的文本视图判定。 */
    public Editable editable() {
        return text;
    }

    public interface OnEditorActionListener {
        boolean onEditorAction(TextView v, int actionId, android.view.KeyEvent event);
    }
}
