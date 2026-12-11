package android.net;

import java.util.HashMap;
import java.util.Map;

/** UrlQuerySanitizer 桩：只做「按名字取 query 值」。 */
public class UrlQuerySanitizer {

    private final Map<String, String> params = new HashMap<>();

    public UrlQuerySanitizer() {
    }

    public UrlQuerySanitizer(String url) {
        setQuery(url);
    }

    public void setQuery(String url) {
        params.clear();
        if (url == null) return;
        int q = url.indexOf('?');
        if (q < 0) return;
        String query = url.substring(q + 1);
        for (String part : query.split("&")) {
            if (part.isEmpty()) continue;
            int eq = part.indexOf('=');
            String key = Uri.decode(eq < 0 ? part : part.substring(0, eq));
            String value = eq < 0 ? "" : Uri.decode(part.substring(eq + 1));
            params.put(key, value);
        }
    }

    public String getValue(String parameter) {
        return params.get(parameter);
    }

    public java.util.Set<String> getParameterSet() {
        return params.keySet();
    }
}
