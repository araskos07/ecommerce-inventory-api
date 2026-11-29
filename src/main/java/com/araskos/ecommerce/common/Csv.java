package com.araskos.ecommerce.common;

import java.util.List;
import java.util.stream.Collectors;

/** Minimal RFC 4180 CSV writer: quotes values that contain commas, quotes or line breaks. */
public final class Csv {

    private Csv() {
    }

    public static String row(Object... values) {
        return List.of(values).stream().map(Csv::cell).collect(Collectors.joining(",")) + "\r\n";
    }

    private static String cell(Object value) {
        if (value == null) {
            return "";
        }
        String text = value.toString();
        // Protect spreadsheet users from formula injection (e.g. a product name starting with "=")
        if (!text.isEmpty() && "=+-@".indexOf(text.charAt(0)) >= 0 && !(value instanceof Number)) {
            text = "'" + text;
        }
        if (text.contains(",") || text.contains("\"") || text.contains("\n") || text.contains("\r")) {
            return "\"" + text.replace("\"", "\"\"") + "\"";
        }
        return text;
    }
}
