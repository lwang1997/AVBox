package android.net;

import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

public final class Uri {
    private final String value;

    private Uri(String value) {
        this.value = value;
    }

    public static Uri parse(String value) {
        return new Uri(value == null ? "" : value);
    }

    public static String decode(String value) {
        try {
            return URLDecoder.decode(value, StandardCharsets.UTF_8.name());
        } catch (Throwable t) {
            return value;
        }
    }

    public static String encode(String value) {
        try {
            return URLEncoder.encode(value, StandardCharsets.UTF_8.name());
        } catch (Throwable t) {
            return value;
        }
    }

    public String getQueryParameter(String name) {
        int q = value.indexOf('?');
        if (q < 0) return null;
        String query = value.substring(q + 1);
        for (String part : query.split("&")) {
            int eq = part.indexOf('=');
            String key = eq < 0 ? part : part.substring(0, eq);
            if (decode(key).equals(name)) return decode(eq < 0 ? "" : part.substring(eq + 1));
        }
        return null;
    }

    public String getHost() {
        try {
            return java.net.URI.create(value).getHost();
        } catch (Throwable t) {
            return null;
        }
    }

    public String getPath() {
        try {
            return java.net.URI.create(value).getPath();
        } catch (Throwable t) {
            return null;
        }
    }

    @Override
    public String toString() {
        return value;
    }
}
