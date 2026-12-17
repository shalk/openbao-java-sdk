package io.github.shalk.openbao;

import java.nio.charset.StandardCharsets;

final class Paths {
    private static final char[] HEX = "0123456789ABCDEF".toCharArray();

    private Paths() { }

    static String encode(String value, boolean listing) {
        if (value == null || (!listing && value.isEmpty())) {
            throw new IllegalArgumentException("Expected a non-empty relative path");
        }
        if (value.isEmpty()) {
            return "";
        }
        String[] segments = value.split("/", -1);
        StringBuilder encoded = new StringBuilder(value.length());
        for (int i = 0; i < segments.length; i++) {
            String segment = segments[i];
            if (i > 0) {
                encoded.append('/');
            }
            if (listing && i > 0 && i == segments.length - 1 && segment.isEmpty()) {
                break;
            }
            if (segment.isEmpty() || segment.equals(".") || segment.equals("..")) {
                throw new IllegalArgumentException("Invalid relative path segment");
            }
            for (int j = 0; j < segment.length();) {
                int cp = segment.codePointAt(j);
                if (Character.isISOControl(cp) || cp == '\\' || (cp >= 0xD800 && cp <= 0xDFFF)) {
                    throw new IllegalArgumentException("Invalid character in path");
                }
                j += Character.charCount(cp);
            }
            for (byte b : segment.getBytes(StandardCharsets.UTF_8)) {
                int c = b & 0xff;
                if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9')
                        || c == '-' || c == '.' || c == '_' || c == '~') {
                    encoded.append((char) c);
                } else {
                    encoded.append('%').append(HEX[c >>> 4]).append(HEX[c & 15]);
                }
            }
        }
        return encoded.toString();
    }
}
