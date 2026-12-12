package android.widget;

import android.content.Context;
import android.text.Editable;

/** EditText 桩：`getText()` 返回与 TextView 共享的可变文本，Compose 输入框直接写它。 */
public class EditText extends TextView {

    private int selection;

    public EditText(Context context) {
        super(context);
    }

    @Override
    public Editable getText() {
        return text;
    }

    public void setSelection(int index) {
        this.selection = index;
    }

    public int getSelectionStart() {
        return selection;
    }

    public void setError(CharSequence error) {
    }
}
