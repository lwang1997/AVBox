package android.content.res;

import android.util.AttributeSet;

/**
 * XmlResourceParser 桩：只作为 `PackageItemInfo.loadXmlMetaData` 的返回类型存在。
 *
 * jar 没有对它的成员调用，也不依赖 org.xmlpull（桌面 JVM 无此包），所以这里保持空接口。
 */
public interface XmlResourceParser extends AttributeSet {

    void close();

    int getEventType();
}
