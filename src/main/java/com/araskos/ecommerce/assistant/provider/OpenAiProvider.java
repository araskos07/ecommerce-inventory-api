package com.araskos.ecommerce.assistant.provider;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;

/**
 * OpenAI models, and any server that speaks the same Chat Completions API (LM Studio, vLLM, llama.cpp,
 * OpenCode and similar gateways): {@code POST <base>/chat/completions} with streaming and function calling.
 * OpenAI itself takes {@code max_completion_tokens}; compatible servers get the older {@code max_tokens}.
 */
public class OpenAiProvider implements ChatProvider {

    public static final String DEFAULT_BASE_URL = "https://api.openai.com/v1";

    private final String id;
    private final String label;
    private final String apiKey;
    private final String baseUrl;
    private final List<String> models;
    private final boolean officialApi;
    private final Duration timeout;
    private final HttpTransport transport;
    private final JsonMapper json;

    public OpenAiProvider(String id, String label, String apiKey, String baseUrl, List<String> models,
                          boolean officialApi, Duration timeout, HttpTransport transport, JsonMapper json) {
        this.id = id;
        this.label = label;
        this.apiKey = apiKey;
        this.baseUrl = AnthropicProvider.stripSlash(baseUrl);
        this.models = List.copyOf(models);
        this.officialApi = officialApi;
        this.timeout = timeout;
        this.transport = transport;
        this.json = json;
    }

    @Override
    public String id() {
        return id;
    }

    @Override
    public String label() {
        return label;
    }

    @Override
    public List<String> models() {
        return models;
    }

    @Override
    public ChatResponse chat(ChatRequest request, Consumer<String> onText, CallGuard guard) {
        Map<String, String> headers = new LinkedHashMap<>();
        if (apiKey != null && !apiKey.isBlank()) {
            headers.put("Authorization", "Bearer " + apiKey);
        }
        StreamReader reader = new StreamReader(onText);
        transport.post(URI.create(baseUrl + "/chat/completions"), headers, json.writeValueAsString(requestBody(request)),
                timeout, guard, reader::line);
        return reader.finish();
    }

    ObjectNode requestBody(ChatRequest request) {
        ObjectNode body = json.createObjectNode();
        body.put("model", request.model());
        body.put("stream", true);
        body.putObject("stream_options").put("include_usage", true);
        body.put(officialApi ? "max_completion_tokens" : "max_tokens", request.maxTokens());
        ArrayNode messages = body.putArray("messages");
        ObjectNode system = messages.addObject();
        system.put("role", "system");
        system.put("content", request.system());
        for (ChatMessage message : request.messages()) {
            switch (message) {
                case ChatMessage.User user -> {
                    ObjectNode m = messages.addObject();
                    m.put("role", "user");
                    m.put("content", user.text());
                }
                case ChatMessage.Assistant assistant -> {
                    ObjectNode m = messages.addObject();
                    m.put("role", "assistant");
                    if (assistant.text().isEmpty() && !assistant.toolCalls().isEmpty()) {
                        m.putNull("content");
                    } else {
                        m.put("content", assistant.text());
                    }
                    if (!assistant.toolCalls().isEmpty()) {
                        ArrayNode calls = m.putArray("tool_calls");
                        for (ToolCall call : assistant.toolCalls()) {
                            ObjectNode c = calls.addObject();
                            c.put("id", call.id());
                            c.put("type", "function");
                            ObjectNode function = c.putObject("function");
                            function.put("name", call.name());
                            function.put("arguments", call.rawArguments() == null ? "{}" : call.rawArguments());
                        }
                    }
                }
                case ChatMessage.ToolResults results -> {
                    for (ChatMessage.ToolResult r : results.results()) {
                        ObjectNode m = messages.addObject();
                        m.put("role", "tool");
                        m.put("tool_call_id", r.callId());
                        m.put("content", r.content());
                    }
                }
            }
        }
        if (!request.tools().isEmpty()) {
            ArrayNode tools = body.putArray("tools");
            for (ToolSpec spec : request.tools()) {
                ObjectNode tool = tools.addObject();
                tool.put("type", "function");
                ObjectNode function = tool.putObject("function");
                function.put("name", spec.name());
                function.put("description", spec.description());
                function.set("parameters", spec.schema());
            }
        }
        return body;
    }

    /** Reads the "data:" chunks of a streamed chat completion. */
    final class StreamReader {

        private final Consumer<String> onText;
        private final StringBuilder text = new StringBuilder();
        private final Map<Integer, String[]> calls = new TreeMap<>(); // index -> {id, name, arguments}
        private String finishReason;
        private boolean refused;
        private long inputTokens;
        private long outputTokens;

        StreamReader(Consumer<String> onText) {
            this.onText = onText;
        }

        void line(String line) {
            if (!line.startsWith("data:")) {
                return;
            }
            String data = line.substring(5).trim();
            if (data.isEmpty() || data.equals("[DONE]")) {
                return;
            }
            JsonNode chunk;
            try {
                chunk = json.readTree(data);
            } catch (JacksonException e) {
                throw new ProviderException(0, "The model provider sent an answer that could not be read", true);
            }
            if (chunk.has("error")) {
                throw ProviderException.forStatus(chunk.path("error").path("code").asInt(500) >= 400
                        ? chunk.path("error").path("code").asInt(500) : 500);
            }
            JsonNode usage = chunk.path("usage");
            if (usage.isObject()) {
                inputTokens = usage.path("prompt_tokens").asLong(inputTokens);
                outputTokens = usage.path("completion_tokens").asLong(outputTokens);
            }
            for (JsonNode choice : chunk.path("choices")) {
                JsonNode delta = choice.path("delta");
                String piece = delta.path("content").asString("");
                if (!piece.isEmpty()) {
                    text.append(piece);
                    onText.accept(piece);
                }
                String refusal = delta.path("refusal").asString("");
                if (!refusal.isEmpty()) {
                    refused = true;
                    text.append(refusal);
                    onText.accept(refusal);
                }
                for (JsonNode call : delta.path("tool_calls")) {
                    String[] c = calls.computeIfAbsent(call.path("index").asInt(calls.size()), k -> new String[]{null, "", ""});
                    if (call.hasNonNull("id")) {
                        c[0] = call.path("id").asString();
                    }
                    JsonNode function = call.path("function");
                    if (function.hasNonNull("name")) {
                        c[1] = c[1] + function.path("name").asString();
                    }
                    if (function.hasNonNull("arguments")) {
                        c[2] = c[2] + function.path("arguments").asString();
                    }
                }
                if (choice.hasNonNull("finish_reason")) {
                    finishReason = choice.path("finish_reason").asString();
                }
            }
        }

        ChatResponse finish() {
            List<ToolCall> toolCalls = new ArrayList<>();
            int n = 0;
            for (String[] c : calls.values()) {
                n++;
                String raw = c[2].isBlank() ? "{}" : c[2];
                JsonNode args;
                try {
                    args = json.readTree(raw);
                } catch (JacksonException e) {
                    args = null;
                }
                toolCalls.add(new ToolCall(c[0] != null ? c[0] : "call_" + n, c[1],
                        args != null && args.isObject() ? args : null, raw));
            }
            ChatResponse.StopReason reason;
            if (refused || "content_filter".equals(finishReason)) {
                reason = ChatResponse.StopReason.REFUSAL;
            } else if ("length".equals(finishReason)) {
                reason = ChatResponse.StopReason.MAX_TOKENS;
            } else if (!toolCalls.isEmpty()) {
                reason = ChatResponse.StopReason.TOOL_USE;
            } else if ("stop".equals(finishReason)) {
                reason = ChatResponse.StopReason.END;
            } else {
                reason = ChatResponse.StopReason.OTHER;
            }
            return new ChatResponse(text.toString(), toolCalls, reason, inputTokens, outputTokens, null);
        }
    }
}
