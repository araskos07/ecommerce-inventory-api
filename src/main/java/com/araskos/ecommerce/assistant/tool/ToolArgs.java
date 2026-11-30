package com.araskos.ecommerce.assistant.tool;

import tools.jackson.databind.JsonNode;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import java.util.Set;

/**
 * The arguments of one tool call, checked against what the tool accepts. Anything unexpected (an unknown
 * argument, a wrong type, a value out of range) ends in {@link ToolArgumentException}, and the tool does not
 * run.
 */
public final class ToolArgs {

    private final JsonNode node;

    public ToolArgs(JsonNode node) {
        if (node == null || !node.isObject()) {
            throw new ToolArgumentException("Arguments must be a JSON object");
        }
        this.node = node;
    }

    /** Refuses arguments the tool does not define. */
    public ToolArgs only(String... names) {
        Set<String> allowed = Set.of(names);
        for (String name : node.propertyNames()) {
            if (!allowed.contains(name)) {
                throw new ToolArgumentException("Unknown argument: " + Clip.text(name, 40));
            }
        }
        return this;
    }

    public String string(String name, int maxLength) {
        JsonNode value = node.get(name);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isString()) {
            throw new ToolArgumentException(name + " must be a string");
        }
        String text = value.asString().strip();
        if (text.length() > maxLength) {
            throw new ToolArgumentException(name + " must be at most " + maxLength + " characters");
        }
        return text.isEmpty() ? null : text;
    }

    public String requiredString(String name, int maxLength) {
        String text = string(name, maxLength);
        if (text == null) {
            throw new ToolArgumentException(name + " is required");
        }
        return text;
    }

    public int integer(String name, int min, int max, int fallback) {
        JsonNode value = node.get(name);
        if (value == null || value.isNull()) {
            return fallback;
        }
        if (!value.isIntegralNumber() || !value.canConvertToInt()) {
            throw new ToolArgumentException(name + " must be a whole number");
        }
        int n = value.asInt();
        if (n < min || n > max) {
            throw new ToolArgumentException(name + " must be between " + min + " and " + max);
        }
        return n;
    }

    public LocalDate date(String name) {
        String text = string(name, 10);
        if (text == null) {
            return null;
        }
        try {
            return LocalDate.parse(text);
        } catch (DateTimeParseException e) {
            throw new ToolArgumentException(name + " must be a date like 2026-01-31");
        }
    }

    public <E extends Enum<E>> E choice(String name, Class<E> type) {
        String text = string(name, 40);
        if (text == null) {
            return null;
        }
        try {
            return Enum.valueOf(type, text.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new ToolArgumentException(name + " is not one of the allowed values");
        }
    }

    /** One of the given lower-case words, or the fallback when missing. */
    public String word(String name, String fallback, String... allowed) {
        String text = string(name, 40);
        if (text == null) {
            return fallback;
        }
        String lower = text.toLowerCase(Locale.ROOT);
        for (String a : allowed) {
            if (a.equals(lower)) {
                return a;
            }
        }
        throw new ToolArgumentException(name + " must be one of " + String.join(", ", allowed));
    }
}
