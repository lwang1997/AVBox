package android.content;

/** 剪贴板管理桩：桌面端只做进程内保存，不碰系统剪贴板。 */
public class ClipboardManager {

    private ClipData clip;

    public ClipData getPrimaryClip() {
        return clip;
    }

    public CharSequence getText() {
        ClipData.Item item = clip == null ? null : clip.getItemAt(0);
        return item == null ? null : item.getText();
    }

    public boolean hasPrimaryClip() {
        return clip != null;
    }

    public void setPrimaryClip(ClipData data) {
        this.clip = data;
    }

    public void clearPrimaryClip() {
        this.clip = null;
    }

    public void addPrimaryClipChangedListener(Object listener) {
    }

    public void removePrimaryClipChangedListener(Object listener) {
    }
}
