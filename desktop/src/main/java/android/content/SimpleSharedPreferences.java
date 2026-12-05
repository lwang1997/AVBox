package android.content;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

/** 用 properties 文件落盘的 SharedPreferences，避免桌面端状态每次启动都丢。 */
public class SimpleSharedPreferences implements SharedPreferences {
    private final File file;
    private final Properties data = new Properties();

    public SimpleSharedPreferences(File file) {
        this.file = file;
        if (file.isFile()) {
            try (FileInputStream in = new FileInputStream(file)) {
                data.load(in);
            } catch (Throwable ignored) {
            }
        }
    }

    private synchronized void save() {
        try (FileOutputStream out = new FileOutputStream(file)) {
            data.store(out, null);
        } catch (Throwable ignored) {
        }
    }

    @Override
    public synchronized Map<String, ?> getAll() {
        Map<String, Object> copy = new HashMap<>();
        for (String key : data.stringPropertyNames()) copy.put(key, data.getProperty(key));
        return copy;
    }

    @Override
    public synchronized String getString(String key, String defValue) {
        return data.getProperty(key, defValue);
    }

    @Override
    public Set<String> getStringSet(String key, Set<String> defValues) {
        return defValues;
    }

    @Override
    public synchronized int getInt(String key, int defValue) {
        try {
            return Integer.parseInt(data.getProperty(key, String.valueOf(defValue)));
        } catch (Throwable t) {
            return defValue;
        }
    }

    @Override
    public synchronized long getLong(String key, long defValue) {
        try {
            return Long.parseLong(data.getProperty(key, String.valueOf(defValue)));
        } catch (Throwable t) {
            return defValue;
        }
    }

    @Override
    public synchronized float getFloat(String key, float defValue) {
        try {
            return Float.parseFloat(data.getProperty(key, String.valueOf(defValue)));
        } catch (Throwable t) {
            return defValue;
        }
    }

    @Override
    public synchronized boolean getBoolean(String key, boolean defValue) {
        String v = data.getProperty(key);
        return v == null ? defValue : Boolean.parseBoolean(v);
    }

    @Override
    public synchronized boolean contains(String key) {
        return data.containsKey(key);
    }

    @Override
    public Editor edit() {
        return new Edit();
    }

    private final class Edit implements Editor {
        private final Map<String, String> puts = new HashMap<>();
        private boolean clear;

        @Override
        public Editor putString(String key, String value) {
            puts.put(key, value);
            return this;
        }

        @Override
        public Editor putStringSet(String key, Set<String> values) {
            puts.put(key, values == null ? null : String.join(",", values));
            return this;
        }

        @Override
        public Editor putInt(String key, int value) {
            puts.put(key, String.valueOf(value));
            return this;
        }

        @Override
        public Editor putLong(String key, long value) {
            puts.put(key, String.valueOf(value));
            return this;
        }

        @Override
        public Editor putFloat(String key, float value) {
            puts.put(key, String.valueOf(value));
            return this;
        }

        @Override
        public Editor putBoolean(String key, boolean value) {
            puts.put(key, String.valueOf(value));
            return this;
        }

        @Override
        public Editor remove(String key) {
            puts.put(key, null);
            return this;
        }

        @Override
        public Editor clear() {
            clear = true;
            return this;
        }

        @Override
        public boolean commit() {
            apply();
            return true;
        }

        @Override
        public void apply() {
            synchronized (SimpleSharedPreferences.this) {
                if (clear) data.clear();
                for (Map.Entry<String, String> entry : puts.entrySet()) {
                    if (entry.getValue() == null) data.remove(entry.getKey());
                    else data.setProperty(entry.getKey(), entry.getValue());
                }
                save();
            }
        }
    }
}
