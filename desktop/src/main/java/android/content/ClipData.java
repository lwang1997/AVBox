package android.content;

/** 剪贴板数据桩：桌面端只在 jar 想做「复制链接」时用到，保留结构与文本读取。 */
public class ClipData {

    private final Item item;
    private final String label;

    public ClipData(CharSequence label, String[] mimeTypes, Item item) {
        this.label = label == null ? "" : label.toString();
        this.item = item;
    }

    public static ClipData newPlainText(CharSequence label, CharSequence text) {
        return new ClipData(label, new String[]{"text/plain"}, new Item(text));
    }

    public static ClipData newInstance(CharSequence label, String[] mimeTypes, Item item) {
        return new ClipData(label, mimeTypes, item);
    }

    public int getItemCount() {
        return item == null ? 0 : 1;
    }

    public Item getItemAt(int index) {
        return index == 0 ? item : null;
    }

    public CharSequence getLabel() {
        return label;
    }

    public static class Item {
        private final CharSequence text;

        public Item(CharSequence text) {
            this.text = text;
        }

        public CharSequence getText() {
            return text;
        }

        public CharSequence coerceToText(Context context) {
            return text;
        }

        public String toString() {
            return text == null ? "" : text.toString();
        }
    }
}
