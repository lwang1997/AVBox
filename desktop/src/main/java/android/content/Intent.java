package android.content;

import android.net.Uri;

public class Intent {
    private String action;

    public Intent() {
    }

    public Intent(String action) {
        this.action = action;
    }

    public Intent setData(Uri data) {
        return this;
    }

    public Intent addFlags(int flags) {
        return this;
    }

    public String getAction() {
        return action;
    }
}
