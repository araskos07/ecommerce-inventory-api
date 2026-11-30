package com.araskos.ecommerce.assistant.tool;

/** Shortens free text typed by people (names, notes, reasons) before it goes to a model. */
public final class Clip {

    public static final int FIELD = 200;

    private Clip() {
    }

    public static String text(String value) {
        return text(value, FIELD);
    }

    public static String text(String value, int max) {
        if (value == null) {
            return null;
        }
        String flat = value.replaceAll("[\\p{Cntrl}&&[^\\n]]", " ").strip();
        return flat.length() > max ? flat.substring(0, max) + "…" : flat;
    }
}
