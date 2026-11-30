package com.araskos.ecommerce.common;

import java.util.Locale;

/**
 * Turns what someone typed into a search box into the value for a "contains" query
 * ({@code column ilike concat('%', :search, '%') escape '\'}): trimmed, lower-cased without the server's
 * locale, and with the pattern characters escaped, so "%" or "A_B" match only themselves.
 */
public final class SearchTerm {

    private SearchTerm() {
    }

    /** "" for no search; the escaped term otherwise. */
    public static String of(String typed) {
        if (typed == null) {
            return "";
        }
        String term = typed.trim().toLowerCase(Locale.ROOT);
        StringBuilder escaped = new StringBuilder(term.length() + 8);
        for (int i = 0; i < term.length(); i++) {
            char c = term.charAt(i);
            if (c == '\\' || c == '%' || c == '_') {
                escaped.append('\\');
            }
            escaped.append(c);
        }
        return escaped.toString();
    }
}
