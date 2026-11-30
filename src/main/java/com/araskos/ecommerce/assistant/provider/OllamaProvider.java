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
import java.util.function.Consumer;

/**
 * Local models through Ollama's own chat API ({@code POST <base>/api/chat}), which streams one JSON object
 * per line and supports tool calling for models such as Qwen. Nothing leaves the machine Ollama runs on.
 */
public class OllamaProvider implements ChatProvider {

    private final String apiKey;
    private final String baseUrl;
    private final List<String> models;
    private final Duration timeout;
    private final HttpTransport transport;
    private final JsonMapper json;

    public OllamaProvider(String apiKey, String baseUrl, List<String> models, Duration timeout,
                          HttpTransport transport, JsonMapper json) {
        this.apiKey = apiKey;
        this.baseUrl = AnthropicProvider.stripSlash(baseUrl);
        this.models = List.copyOf(models);
        this.timeout = timeout;
        this.transport = transport;
        this.json = json;
    }

    @Override
    public String id() {
        return "ollama";
    }

    @Override
    public String label() {
        return "Ollama";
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
        transport.post(URI.create(baseUrl + "/api/chat"), headers, json.writeValueAsString(requestBody(request)),
                timeout, guard, reader::line);
        return reader.finish();
    }

    ObjectNode requestBody(ChatRequest request) {
        ObjectNode body = json.createObjectNode();
        body.put("model", request.model());
        body.put("stream", true);
        body.putObject("options").put("num_predict", request.maxTokens());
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
                    m.put("content", assistant.text());
                    if (!assistant.toolCalls().isEmpty()) {
                        ArrayNode calls = m.putArray("tool_calls");
                        for (ToolCall call : assistant.toolCalls()) {
                            ObjectNode function = calls.addObject().putObject("function");
                            function.put("name", call.name());
                            function.set("arguments", call.arguments() != null ? call.arguments() : json.createObjectNode());
                        }
                    }
                }
                case ChatMessage.ToolResults results -> {
                    for (ChatMessage.ToolResult r : results.results()) {
                        ObjectNode m = messages.addObject();
                        m.put("role", "tool");
                        m.put("tool_name", r.name());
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

    /** Reads the newline-delimited JSON objects of a streamed Ollama chat answer. */
    final class StreamReader {

        private final Consumer<String> onText;
        private final StringBuilder text = new StringBuilder();
        private final List<ToolCall> calls = new ArrayList<>();
        private String doneReason;
        private long inputTokens;
        private long outputTokens;

        StreamReader(Consumer<String> onText) {
            this.onText = onText;
        }

        void line(String line) {
            String data = line.trim();
            if (data.isEmpty()) {
                return;
            }
            JsonNode chunk;
            try {
                chunk = json.readTree(data);
            } catch (JacksonException e) {
                throw new ProviderException(0, "The model provider sent an answer that could not be read", true);
            }
            if (chunk.hasNonNull("error")) {
                throw ProviderException.forStatus(500);
            }
            JsonNode message = chunk.path("message");
            String piece = message.path("content").asString("");
            if (!piece.isEmpty()) {
                text.append(piece);
                onText.accept(piece);
            }
            for (JsonNode call : message.path("tool_calls")) {
                JsonNode function = call.path("function");
                JsonNode args = function.path("arguments");
                String raw;
                if (args.isString()) {
                    raw = args.asString();
                    try {
                        args = json.readTree(raw);
                    } catch (JacksonException e) {
                        args = null;
                    }
                } else {
                    raw = json.writeValueAsString(args);
                }
                String id = call.hasNonNull("id") ? call.path("id").asString() : "call_" + (calls.size() + 1);
                calls.add(new ToolCall(id, function.path("name").asString(""), args != null && args.isObject() ? args : null, raw));
            }
            if (chunk.path("done").asBoolean(false)) {
                doneReason = chunk.path("done_reason").asString("stop");
                inputTokens = chunk.path("prompt_eval_count").asLong(0);
                outputTokens = chunk.path("eval_count").asLong(0);
            }
        }

        ChatResponse finish() {
            ChatResponse.StopReason reason;
            if ("length".equals(doneReason)) {
                reason = ChatResponse.StopReason.MAX_TOKENS;
            } else if (!calls.isEmpty()) {
                reason = ChatResponse.StopReason.TOOL_USE;
            } else if (doneReason != null) {
                reason = ChatResponse.StopReason.END;
            } else {
                reason = ChatResponse.StopReason.OTHER;
            }
            return new ChatResponse(text.toString(), calls, reason, inputTokens, outputTokens, null);
        }
    }
}
