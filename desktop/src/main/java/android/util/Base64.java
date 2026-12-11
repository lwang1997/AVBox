package android.util;

public final class Base64 {
    public static final int DEFAULT = 0;
    public static final int NO_PADDING = 1;
    public static final int NO_WRAP = 2;
    public static final int CRLF = 4;
    public static final int URL_SAFE = 8;
    public static final int NO_CLOSE = 16;

    private Base64() {
    }

    public static String encodeToString(byte[] input, int flags) {
        if (input == null) return null;
        java.util.Base64.Encoder encoder = (flags & URL_SAFE) != 0
                ? java.util.Base64.getUrlEncoder()
                : java.util.Base64.getEncoder();
        if ((flags & NO_PADDING) != 0) encoder = encoder.withoutPadding();
        return encoder.encodeToString(input);
    }

    public static byte[] decode(String str, int flags) {
        if (str == null) return null;
        String text = str.trim();
        if ((flags & URL_SAFE) != 0) {
            text = text.replace('-', '+').replace('_', '/');
        }
        try {
            return java.util.Base64.getMimeDecoder().decode(text);
        } catch (Throwable t) {
            return new byte[0];
        }
    }

    /** 与 Android 同签名：从 [offset, input.length) 开始解。 */
    public static byte[] decode(byte[] input, int flags) {
        if (input == null) return null;
        return decode(new String(input, java.nio.charset.StandardCharsets.US_ASCII), flags);
    }

    public static byte[] decode(byte[] input, int offset, int len, int flags) {
        if (input == null) return null;
        return decode(new String(input, offset, len, java.nio.charset.StandardCharsets.US_ASCII), flags);
    }

    public static byte[] encode(byte[] input, int flags) {
        String text = encodeToString(input, flags);
        return text == null ? null : text.getBytes(java.nio.charset.StandardCharsets.US_ASCII);
    }

    public static byte[] encode(byte[] input, int offset, int len, int flags) {
        byte[] slice = new byte[len];
        System.arraycopy(input, offset, slice, 0, len);
        return encode(slice, flags);
    }
}
