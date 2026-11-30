package com.araskos.ecommerce.assistant.provider;

import java.util.Collection;
import java.util.regex.Pattern;

/** Removes credentials from text before it is logged. */
public final class Redaction {

    // Key-shaped words: "sk-...", "sk-ant-...", "Bearer ...", even when partly masked by the provider
    private static final Pattern KEY_LIKE = Pattern.compile(
            "(?i)(bearer\\s+\\S+|\\b(sk|pk|rk|key|token)[-_][A-Za-z0-9_\\-*.]{4,})");

    private Redaction() {
    }

    public static String redact(String text, Collection<String> secrets, int maxLength) {
        if (text == null) {
            return "";
        }
        String out = text;
        for (String secret : secrets) {
            if (secret != null && secret.length() >= 6) {
                out = out.replace(secret, "[redacted]");
                // An "Authorization: Bearer <key>" value: also remove the bare key
                if (secret.regionMatches(true, 0, "Bearer ", 0, 7) && secret.length() > 13) {
                    out = out.replace(secret.substring(7), "[redacted]");
                }
            }
        }
        out = KEY_LIKE.matcher(out).replaceAll("[redacted]");
        out = out.replaceAll("[\\r\\n\\t]+", " ");
        return out.length() > maxLength ? out.substring(0, maxLength) + "…" : out;
    }
}
