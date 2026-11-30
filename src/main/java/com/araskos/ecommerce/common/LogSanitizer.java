package com.araskos.ecommerce.common;

/** Bounds untrusted log fields and keeps them on one line. */
public final class LogSanitizer {

    private static final int MAX_LENGTH = 256;

    private LogSanitizer() {
    }

    public static String sanitize(String value) {
        if (value == null) {
            return "-";
        }
        int length = Math.min(value.length(), MAX_LENGTH);
        StringBuilder safe = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            char c = value.charAt(i);
            safe.append(Character.isISOControl(c) ? '_' : c);
        }
        return safe.toString();
    }
}
