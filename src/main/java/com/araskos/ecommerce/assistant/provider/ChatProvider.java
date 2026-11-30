package com.araskos.ecommerce.assistant.provider;

import java.util.List;
import java.util.function.Consumer;

/**
 * A model provider (Anthropic, OpenAI, Ollama, any OpenAI-compatible server). Each one translates the common
 * {@link ChatRequest} to its own wire format, streams the answer text to {@code onText} as it arrives, and
 * returns the complete answer with any tool calls.
 */
public interface ChatProvider {

    /** Short stable id used in model ids, e.g. "anthropic" in "anthropic:claude-opus-5-5". */
    String id();

    /** Name shown in the model picker. */
    String label();

    /** The models the owner allowed for this provider, in the order they should be offered. */
    List<String> models();

    /**
     * Runs one model call. Throws {@link ProviderException} when the provider answers with an error;
     * its message is safe to show and never contains credentials.
     */
    ChatResponse chat(ChatRequest request, Consumer<String> onText, CallGuard guard);
}
