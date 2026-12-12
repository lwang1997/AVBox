package android.content;

import android.content.pm.PackageManager;
import android.content.pm.ProviderInfo;
import android.content.res.XmlResourceParser;
import android.net.Uri;

/**
 * ContentProvider 桩：`merge/FM/o/d`（FileProvider 的路径解析）直接继承它。
 *
 * 该子类只有静态方法、没有覆盖任何生命周期方法，所以这里只需保证类型存在、
 * 父类可加载；方法返回安全值，不做实际 IPC。
 */
public abstract class ContentProvider {

    private Context context;

    public boolean onCreate() {
        return true;
    }

    public void onLowMemory() {
    }

    public void onTrimMemory(int level) {
    }

    public String getType(Uri uri) {
        return null;
    }

    public final Context getContext() {
        return context;
    }

    public void attachInfo(Context context, ProviderInfo info) {
        this.context = context;
    }

    public XmlResourceParser loadXmlMetaData(PackageManager packageManager, String name) {
        return null;
    }
}
