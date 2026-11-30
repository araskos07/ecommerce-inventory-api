package com.araskos.ecommerce.common;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.ResourceBundle;

/** Localises generated CSV metadata while preserving escaped user data and numeric cells verbatim. */
public final class CsvTranslations {
    private static final List<String> LANGUAGES = List.of("en", "pl", "tr", "de", "es");

    private CsvTranslations() {
    }

    public static String language(String lang, String acceptLanguage) {
        if (lang != null && LANGUAGES.contains(lang.toLowerCase(Locale.ROOT))) {
            return lang.toLowerCase(Locale.ROOT);
        }
        if (acceptLanguage != null) {
            try {
                String match = Locale.lookupTag(Locale.LanguageRange.parse(acceptLanguage), LANGUAGES);
                if (match != null) {
                    return match;
                }
            } catch (IllegalArgumentException ignored) {
                // Malformed language preferences use the default language.
            }
        }
        return "en";
    }

    public static String localize(String csv, String lang, String acceptLanguage) {
        ResourceBundle messages = ResourceBundle.getBundle("i18n.csv", Locale.forLanguageTag(language(lang, acceptLanguage)),
                ResourceBundle.Control.getNoFallbackControl(ResourceBundle.Control.FORMAT_PROPERTIES));
        List<String> headers = new ArrayList<>();
        StringBuilder output = new StringBuilder(csv.length());
        boolean quoted = false;
        int row = 0;
        int column = 0;
        int start = 0;
        for (int i = 0; i < csv.length(); i++) {
            char ch = csv.charAt(i);
            if (ch == '"') {
                if (quoted && i + 1 < csv.length() && csv.charAt(i + 1) == '"') {
                    i++;
                } else {
                    quoted = !quoted;
                }
            } else if (!quoted && (ch == ',' || ch == '\r' || ch == '\n')) {
                String cell = csv.substring(start, i);
                if (row == 0) {
                    headers.add(cell);
                    output.append(translated(messages, "header." + cell));
                } else if (List.of("status", "movement_type", "type").contains(headers.get(column))) {
                    output.append(translated(messages, "enum." + cell));
                } else {
                    output.append(cell);
                }
                output.append(ch);
                if (ch == ',') {
                    column++;
                } else {
                    if (ch == '\r' && i + 1 < csv.length() && csv.charAt(i + 1) == '\n') {
                        output.append('\n');
                        i++;
                    }
                    row++;
                    column = 0;
                }
                start = i + 1;
            }
        }
        output.append(csv, start, csv.length());
        return output.toString();
    }

    private static String translated(ResourceBundle messages, String key) {
        String row = Csv.row(messages.getString(key));
        return row.substring(0, row.length() - 2);
    }
}
