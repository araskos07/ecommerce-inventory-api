package com.araskos.ecommerce.assistant.provider;

import java.util.List;

/**
 * One model call. {@code system} is the fixed system prompt; nothing that changes between requests belongs
 * in it, so providers that cache the start of a prompt can reuse it.
 */
public record ChatRequest(String model, String system, List<ToolSpec> tools, List<ChatMessage> messages,
                          int maxTokens) {

    public ChatRequest {
        tools = List.copyOf(tools);
        messages = List.copyOf(messages);
    }
}
