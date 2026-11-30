package com.araskos.ecommerce.assistant.provider;

import tools.jackson.databind.JsonNode;

import java.util.List;

/** One message of a conversation, in a shape every provider can translate to its own format. */
public sealed interface ChatMessage {

    /** A question or earlier message from the signed-in person. */
    record User(String text) implements ChatMessage {
    }

    /**
     * A model answer. {@code raw} holds the provider's own copy of the answer when it has to be sent back
     * unchanged in the next step (for example the content blocks of a Messages API answer); it is null for
     * earlier answers the browser sends as plain text.
     */
    record Assistant(String text, List<ToolCall> toolCalls, JsonNode raw) implements ChatMessage {
        public Assistant {
            toolCalls = toolCalls == null ? List.of() : List.copyOf(toolCalls);
        }

        public static Assistant text(String text) {
            return new Assistant(text, List.of(), null);
        }
    }

    /** The answers to the tool calls of the previous assistant message, in one message. */
    record ToolResults(List<ToolResult> results) implements ChatMessage {
        public ToolResults {
            results = List.copyOf(results);
        }
    }

    record ToolResult(String callId, String name, String content, boolean error) {
    }
}
