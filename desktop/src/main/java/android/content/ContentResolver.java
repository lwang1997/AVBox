package android.content;

import java.io.FileNotFoundException;
import java.io.InputStream;

import android.net.Uri;

/**
 * ContentResolver 桩。
 *
 * 动态 jar 里最常见的用途只有 `Settings.Secure.getString(cr, "android_id")` 这一类，
 * 桌面端没有 Provider 体系，这里只提供不会被调用到的安全空实现。
 */
public class ContentResolver {
    public String getType(Uri uri) {
        return null;
    }

    public InputStream openInputStream(Uri uri) throws FileNotFoundException {
        throw new FileNotFoundException(String.valueOf(uri));
    }

    public void notifyChange(Uri uri, Object observer) {
    }

    public void registerContentObserver(Uri uri, boolean notifyForDescendants, Object observer) {
    }

    public void unregisterContentObserver(Object observer) {
    }
}
