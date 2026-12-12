package android.util;

/**
 * AttributeSet 桩：只作为 `Button(Context, AttributeSet, int)` 等构造函数的形参类型。
 *
 * jar 不会在桌面端对 XML 属性做真实解析（`loadXmlMetaData` 返回 null），所以保持空接口。
 */
public interface AttributeSet {

    int getAttributeCount();

    String getAttributeName(int index);

    String getAttributeValue(int index);

    String getAttributeValue(String namespace, String name);

    int getAttributeIntValue(String namespace, String name, int defaultValue);
}
