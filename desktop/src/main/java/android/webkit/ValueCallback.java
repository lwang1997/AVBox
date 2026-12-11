package android.webkit;

/** 与真实 API 同签名：`android.webkit.ValueCallback<T>` 是顶层接口。 */
public interface ValueCallback<T> {
    void onReceiveValue(T value);
}
