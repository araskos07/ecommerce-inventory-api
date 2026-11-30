package com.araskos.ecommerce.assistant.tool;

/** The model called a tool with arguments that do not fit its schema; the message is sent back to it. */
public class ToolArgumentException extends RuntimeException {

    public ToolArgumentException(String message) {
        super(message);
    }
}
