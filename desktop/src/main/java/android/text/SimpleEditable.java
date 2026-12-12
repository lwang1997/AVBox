package android.text;

/** Editable 的简单实现：一个可变字符串，够配置中心用。 */
public final class SimpleEditable implements Editable {

    private String value = "";

    public SimpleEditable() {
    }

    public SimpleEditable(CharSequence initial) {
        setText(initial);
    }

    @Override
    public Editable setText(CharSequence text) {
        this.value = text == null ? "" : text.toString();
        return this;
    }

    @Override
    public void clear() {
        this.value = "";
    }

    @Override
    public void append(CharSequence text) {
        if (text != null) this.value = this.value + text;
    }

    @Override
    public int length() {
        return value.length();
    }

    @Override
    public char charAt(int index) {
        return value.charAt(index);
    }

    @Override
    public CharSequence subSequence(int start, int end) {
        return value.subSequence(start, end);
    }

    @Override
    public String toString() {
        return value;
    }
}
