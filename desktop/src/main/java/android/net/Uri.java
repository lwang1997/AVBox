package android.net;

import java.io.File;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Uri 桩：够 jar 做「解析 scheme/host → 拼 query → 再 getQueryParameter」这一套。
 *
 * 刻意不用 `java.net.URI` 做唯一真相：站点给的地址经常带空格、中文或未转义的 `|`，
 * `URI.create` 直接抛异常。这里用手写解析 + 只在需要时借 URI 取 host。
 */
public final class Uri {

    private final String value;

    private Uri(String value) {
        this.value = value == null ? "" : value;
    }

    public static Uri parse(String value) {
        return new Uri(value);
    }

    public static Uri fromFile(File file) {
        if (file == null) return new Uri("");
        return new Uri(file.toURI().toString());
    }

    public static Uri fromParts(String scheme, String ssp, String fragment) {
        StringBuilder sb = new StringBuilder();
        if (scheme != null) sb.append(scheme).append(':');
        if (ssp != null) sb.append(ssp);
        if (fragment != null) sb.append('#').append(fragment);
        return new Uri(sb.toString());
    }

    public static Uri withAppendedPath(Uri base, String pathSegment) {
        return base.buildUpon().appendEncodedPath(pathSegment).build();
    }

    public static String decode(String value) {
        if (value == null) return null;
        try {
            return URLDecoder.decode(value, StandardCharsets.UTF_8.name());
        } catch (Throwable t) {
            return value;
        }
    }

    public static String encode(String value) {
        return encode(value, null);
    }

    /** 允许保留字符：Android 语义是「除 allow 里列出的字符外全部转义」。 */
    public static String encode(String value, String allow) {
        if (value == null) return null;
        try {
            return URLEncoder.encode(value, StandardCharsets.UTF_8.name()).replace("+", "%20");
        } catch (Throwable t) {
            return value;
        }
    }

    public String getScheme() {
        int colon = value.indexOf(':');
        if (colon <= 0) return null;
        String scheme = value.substring(0, colon);
        for (int i = 0; i < scheme.length(); i++) {
            char c = scheme.charAt(i);
            boolean ok = Character.isLetterOrDigit(c) || c == '+' || c == '-' || c == '.';
            if (!ok) return null;
        }
        return scheme;
    }

    /** `//user:pass@host:port/path` 里取 authority。 */
    private String authority() {
        String rest = value;
        int colon = rest.indexOf(':');
        if (colon > 0 && getScheme() != null) rest = rest.substring(colon + 1);
        if (!rest.startsWith("//")) return null;
        rest = rest.substring(2);
        int end = rest.length();
        for (int i = 0; i < rest.length(); i++) {
            char c = rest.charAt(i);
            if (c == '/' || c == '?' || c == '#') {
                end = i;
                break;
            }
        }
        return rest.substring(0, end);
    }

    public String getAuthority() {
        return authority();
    }

    public String getUserInfo() {
        String auth = authority();
        if (auth == null) return null;
        int at = auth.lastIndexOf('@');
        return at < 0 ? null : auth.substring(0, at);
    }

    public String getHost() {
        String auth = authority();
        if (auth == null) return null;
        int at = auth.lastIndexOf('@');
        if (at >= 0) auth = auth.substring(at + 1);
        int port = auth.lastIndexOf(':');
        if (port >= 0 && port > auth.lastIndexOf(']')) auth = auth.substring(0, port);
        return auth.isEmpty() ? null : auth;
    }

    public int getPort() {
        String auth = authority();
        if (auth == null) return -1;
        int at = auth.lastIndexOf('@');
        if (at >= 0) auth = auth.substring(at + 1);
        int colon = auth.lastIndexOf(':');
        if (colon < 0) return -1;
        try {
            return Integer.parseInt(auth.substring(colon + 1));
        } catch (Throwable t) {
            return -1;
        }
    }

    public String getPath() {
        String rest = value;
        int colon = rest.indexOf(':');
        if (colon > 0 && getScheme() != null) rest = rest.substring(colon + 1);
        if (rest.startsWith("//")) {
            int slash = rest.indexOf('/', 2);
            if (slash < 0) return "";
            rest = rest.substring(slash);
        }
        int end = rest.length();
        for (int i = 0; i < rest.length(); i++) {
            char c = rest.charAt(i);
            if (c == '?' || c == '#') {
                end = i;
                break;
            }
        }
        return rest.substring(0, end);
    }

    public String getQuery() {
        int q = value.indexOf('?');
        if (q < 0) return null;
        int end = value.indexOf('#', q);
        return end < 0 ? value.substring(q + 1) : value.substring(q + 1, end);
    }

    public String getFragment() {
        int f = value.indexOf('#');
        return f < 0 ? null : value.substring(f + 1);
    }

    public String getLastPathSegment() {
        String path = getPath();
        if (path == null || path.isEmpty()) return null;
        String trimmed = path.endsWith("/") ? path.substring(0, path.length() - 1) : path;
        int slash = trimmed.lastIndexOf('/');
        String last = slash < 0 ? trimmed : trimmed.substring(slash + 1);
        return last.isEmpty() ? null : decode(last);
    }

    public List<String> getPathSegments() {
        List<String> out = new ArrayList<>();
        String path = getPath();
        if (path == null) return out;
        for (String part : path.split("/")) {
            if (!part.isEmpty()) out.add(decode(part));
        }
        return out;
    }

    public String getQueryParameter(String name) {
        String query = getQuery();
        if (query == null) return null;
        for (String part : query.split("&")) {
            int eq = part.indexOf('=');
            String key = eq < 0 ? part : part.substring(0, eq);
            if (decode(key).equals(name)) return decode(eq < 0 ? "" : part.substring(eq + 1));
        }
        return null;
    }

    public java.util.Set<String> getQueryParameterNames() {
        java.util.LinkedHashSet<String> names = new java.util.LinkedHashSet<>();
        String query = getQuery();
        if (query == null) return names;
        for (String part : query.split("&")) {
            int eq = part.indexOf('=');
            names.add(decode(eq < 0 ? part : part.substring(0, eq)));
        }
        return names;
    }

    public boolean isAbsolute() {
        return getScheme() != null;
    }

    public Builder buildUpon() {
        return new Builder(this);
    }

    @Override
    public String toString() {
        return value;
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof Uri && value.equals(((Uri) o).value);
    }

    @Override
    public int hashCode() {
        return value.hashCode();
    }

    /** 逐段累加拼装，未设置的段保持原值（`buildUpon()` 语义）。 */
    public static final class Builder {
        private String scheme;
        private String authority;
        private String path;
        private final List<String> query = new ArrayList<>();
        private String fragment;

        public Builder() {
        }

        public Builder(Uri base) {
            if (base == null) return;
            this.scheme = base.getScheme();
            this.authority = base.getAuthority();
            this.path = base.getPath();
            this.fragment = base.getFragment();
            String q = base.getQuery();
            if (q != null) {
                for (String part : q.split("&")) {
                    if (!part.isEmpty()) query.add(part);
                }
            }
        }

        public Builder scheme(String scheme) {
            this.scheme = scheme;
            return this;
        }

        public Builder authority(String authority) {
            this.authority = authority;
            return this;
        }

        public Builder encodedAuthority(String authority) {
            this.authority = authority;
            return this;
        }

        public Builder path(String path) {
            this.path = path;
            return this;
        }

        public Builder encodedPath(String path) {
            this.path = path;
            return this;
        }

        public Builder appendPath(String segment) {
            return appendEncodedPath(encode(segment));
        }

        public Builder appendEncodedPath(String segment) {
            if (path == null || path.isEmpty()) {
                path = "/" + segment;
            } else {
                path = path.endsWith("/") ? path + segment : path + "/" + segment;
            }
            return this;
        }

        public Builder appendQueryParameter(String key, String value) {
            query.add(encode(key) + "=" + encode(value));
            return this;
        }

        public Builder encodedQuery(String segment) {
            query.clear();
            if (segment != null) {
                for (String part : segment.split("&")) {
                    if (!part.isEmpty()) query.add(part);
                }
            }
            return this;
        }

        public Builder query(String query) {
            return encodedQuery(query);
        }

        public Builder fragment(String fragment) {
            this.fragment = fragment;
            return this;
        }

        public Builder opaquePart(String opaquePart) {
            this.path = opaquePart;
            return this;
        }

        public Uri build() {
            StringBuilder sb = new StringBuilder();
            if (scheme != null) sb.append(scheme).append(':');
            if (authority != null) sb.append("//").append(authority);
            if (path != null) sb.append(path);
            if (!query.isEmpty()) sb.append('?').append(String.join("&", query));
            if (fragment != null) sb.append('#').append(fragment);
            return new Uri(sb.toString());
        }

        @Override
        public String toString() {
            return build().toString();
        }
    }
}
