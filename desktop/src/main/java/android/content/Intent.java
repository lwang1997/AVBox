package android.content;

import android.net.Uri;

/** Intent 桩：只保存 action/组件/少量 extras，桌面端不会真的启动 Activity。 */
public class Intent {
    public static final int FLAG_ACTIVITY_NEW_TASK = 0x10000000;
    public static final String ACTION_VIEW = "android.intent.action.VIEW";

    private String action;
    private Uri data;
    private ComponentName component;
    private final android.os.Bundle extras = new android.os.Bundle();

    public Intent() {
    }

    public Intent(String action) {
        this.action = action;
    }

    public Intent(String action, Uri data) {
        this.action = action;
        this.data = data;
    }

    public Intent setData(Uri data) {
        this.data = data;
        return this;
    }

    public Uri getData() {
        return data;
    }

    public Intent setDataAndType(Uri data, String type) {
        this.data = data;
        return this;
    }

    public Intent addFlags(int flags) {
        return this;
    }

    public Intent setFlags(int flags) {
        return this;
    }

    public Intent setComponent(ComponentName component) {
        this.component = component;
        return this;
    }

    public ComponentName getComponent() {
        return component;
    }

    public Intent setClassName(Context context, String className) {
        this.component = new ComponentName(context, className);
        return this;
    }

    public Intent setClassName(String pkg, String className) {
        this.component = new ComponentName(pkg, className);
        return this;
    }

    public Intent setPackage(String pkg) {
        return this;
    }

    public Intent putExtra(String name, String value) {
        extras.putString(name, value);
        return this;
    }

    public Intent putExtra(String name, int value) {
        extras.putInt(name, value);
        return this;
    }

    public Intent putExtra(String name, long value) {
        extras.putLong(name, value);
        return this;
    }

    public Intent putExtra(String name, boolean value) {
        extras.putBoolean(name, value);
        return this;
    }

    public Intent putExtras(android.os.Bundle bundle) {
        extras.putAll(bundle);
        return this;
    }

    public String getStringExtra(String name) {
        return extras.getString(name);
    }

    public int getIntExtra(String name, int def) {
        return extras.getInt(name, def);
    }

    public android.os.Bundle getExtras() {
        return extras;
    }

    public String getAction() {
        return action;
    }

    public String getType() {
        return null;
    }
}
