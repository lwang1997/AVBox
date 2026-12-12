package android.text;

/**
 * Editable 桩：jar 只对 `EditText.getText()` 的结果调 toString()。
 * 桌面端另外用它做 Compose 输入框的双向绑定（{@link #setText}）。
 */
public interface Editable extends CharSequence {

    Editable setText(CharSequence text);

    void clear();

    void append(CharSequence text);
}
