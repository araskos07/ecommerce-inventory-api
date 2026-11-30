package com.araskos.ecommerce.assistant.tool;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Prepares free text typed by people (names, notes, reasons, invoice numbers) before it goes to a model:
 * removes control characters, replaces email addresses and phone numbers that someone typed into it, and
 * shortens it.
 */
public final class Clip {

    public static final int FIELD = 200;

    private static final Pattern EMAIL = Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+)+");
    // A run of digits with phone-style separators; it must not continue a word, code or number (ORD-000334,
    // €12.50, #12), so order numbers, SKUs and amounts are left alone
    private static final Pattern PHONE = Pattern.compile("(?<![\\w.,#€$/-])\\+?\\(?\\d[\\d ()/-]{5,}\\d(?![\\w.,]\\d|\\w)");
    private static final Pattern DATE = Pattern.compile("\\d{4}-\\d{2}-\\d{2}");

    private Clip() {
    }

    public static String text(String value) {
        return text(value, FIELD);
    }

    public static String text(String value, int max) {
        if (value == null) {
            return null;
        }
        String flat = scrub(value.replaceAll("[\\p{Cntrl}&&[^\\n]]", " ")).strip();
        return flat.length() > max ? flat.substring(0, max) + "…" : flat;
    }

    /** Replaces email addresses and phone numbers (seven digits or more, dates excepted). */
    static String scrub(String text) {
        String out = EMAIL.matcher(text).replaceAll("[email removed]");
        Matcher m = PHONE.matcher(out);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String found = m.group();
            long digits = found.chars().filter(Character::isDigit).count();
            boolean phone = digits >= 7 && !DATE.matcher(found).matches();
            m.appendReplacement(sb, Matcher.quoteReplacement(phone ? "[phone removed]" : found));
        }
        m.appendTail(sb);
        return sb.toString();
    }
}
