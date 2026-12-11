package android.content.pm;

/** ProviderInfo 桩：只保留 `metaData`，供 `resolveContentProvider` 返回值用。 */
public class ProviderInfo extends PackageItemInfo {
    public String authority;
    public android.os.Bundle metaData;
    public boolean exported;
    public int grantUriPermissions;
}
