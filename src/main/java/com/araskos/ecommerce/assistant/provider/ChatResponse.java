package com.araskos.ecommerce.assistant.provider;

import tools.jackson.databind.JsonNode;

import java.util.List;

/**
 * What one model call returned. Token counts are what the provider reported for this call (input includes
 * any cached part of the prompt); {@code raw} is the provider's own copy of the answer, see
 * {@link ChatMessage.Assistant}.
 */
public record ChatResponse(String text, List<ToolCall> toolCalls, StopReason stopReason,
                           long inputTokens, long outputTokens, JsonNode raw) {

    public ChatResponse {
        toolCalls = toolCalls == null ? List.of() : List.copyOf(toolCalls);
        text = text == null ? "" : text;
    }

    public ChatMessage.Assistant asMessage() {
        return new ChatMessage.Assistant(text, toolCalls, raw);
    }

    public enum StopReason {
        /** The model finished its answer. */
        END,
        /** The model wants the tool calls run before it continues. */
        TOOL_USE,
        /** The answer was cut off at the output limit; tool calls in it may be incomplete. */
        MAX_TOKENS,
        /** The provider or model declined the request. */
        REFUSAL,
        OTHER
    }
}
