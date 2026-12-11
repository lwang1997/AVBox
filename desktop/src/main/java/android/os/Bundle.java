package android.os;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** Bundle 桩：只做内存键值容器，jar 用它传参/存状态。 */
public class Bundle {

    private final Map<String, Object> map = new HashMap<>();

    public Bundle() {
    }

    public int size() {
        return map.size();
    }

    public boolean isEmpty() {
        return map.isEmpty();
    }

    public Set<String> keySet() {
        return map.keySet();
    }

    public boolean containsKey(String key) {
        return map.containsKey(key);
    }

    public Object get(String key) {
        return map.get(key);
    }

    public void putAll(Bundle other) {
        if (other != null) map.putAll(other.map);
    }

    public void remove(String key) {
        map.remove(key);
    }

    public void clear() {
        map.clear();
    }

    public Bundle putString(String key, String value) {
        map.put(key, value);
        return this;
    }

    public Bundle putInt(String key, int value) {
        map.put(key, value);
        return this;
    }

    public Bundle putLong(String key, long value) {
        map.put(key, value);
        return this;
    }

    public Bundle putBoolean(String key, boolean value) {
        map.put(key, value);
        return this;
    }

    public Bundle putStringArrayList(String key, java.util.ArrayList<String> value) {
        map.put(key, value);
        return this;
    }

    public String getString(String key) {
        Object v = map.get(key);
        return v instanceof String ? (String) v : null;
    }

    public String getString(String key, String def) {
        String v = getString(key);
        return v == null ? def : v;
    }

    public int getInt(String key) {
        return getInt(key, 0);
    }

    public int getInt(String key, int def) {
        Object v = map.get(key);
        return v instanceof Number ? ((Number) v).intValue() : def;
    }

    public long getLong(String key) {
        return getLong(key, 0L);
    }

    public long getLong(String key, long def) {
        Object v = map.get(key);
        return v instanceof Number ? ((Number) v).longValue() : def;
    }

    public boolean getBoolean(String key) {
        return getBoolean(key, false);
    }

    public boolean getBoolean(String key, boolean def) {
        Object v = map.get(key);
        return v instanceof Boolean ? (Boolean) v : def;
    }

    @SuppressWarnings("unchecked")
    public java.util.ArrayList<String> getStringArrayList(String key) {
        Object v = map.get(key);
        return v instanceof java.util.ArrayList ? (java.util.ArrayList<String>) v : null;
    }
}
