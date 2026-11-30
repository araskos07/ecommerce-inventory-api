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
 * Claude models through the Anthropic Messages API ({@code POST /v1/messages}) with streaming and tool use.
 * <ul>
 *   <li>The fixed system prompt carries a cache breakpoint, so the tool list and system prompt are read
 *       from the prompt cache on every step after the first.</li>
 *   <li>Thinking stays at the model's default (adaptive on current models); {@code output_config.effort}
 *       sets how much it thinks. Thinking blocks are passed back unchanged within a question, as the API
 *       requires during tool use.</li>
 *   <li>On the Anthropic API itself, models that support it get server-side refusal fallbacks
 *       ({@code fallbacks: "default"}), and tool inputs stream as they are generated
 *       ({@code eager_input_streaming}); every tool input is validated by the tool before it runs.</li>
 * </ul>
 */
public class AnthropicProvider implements ChatProvider {

    public static final String DEFAULT_BASE_URL = "https://api.anthropic.com";
    static final String API_VERSION = "2026-10-21";
    static final String FALLBACK_BETA = "server-side-fallback-2026-07-01";

    // Models that accept output_config.effort, and models with server-side refusal fallbacks
    private static final List<String> EFFORT_PREFIXES = List.of("claude-opus-5", "claude-opus-4-8", "claude-opus-4-7",
            "claude-opus-4-6", "claude-sonnet-5", "claude-sonnet-4-6", "claude-haiku-5", "claude-fable", "claude-mythos");
    private static final List<String> FALLBACK_MODELS = List.of("claude-opus-5-5", "claude-opus-5", "claude-sonnet-5-5",
            "claude-fable-5-2", "claude-fable-5-1", "claude-mythos-5-2", "claude-mythos-5-1");

    private final String apiKey;
    private final String baseUrl;
    private final List<String> models;
    private final String effort;
    private final boolean fallbacks;
    private final Duration timeout;
    private final HttpTransport transport;
    private final JsonMapper json;

    public AnthropicProvider(String apiKey, String baseUrl, List<String> models, String effort, boolean fallbacks,
                             Duration timeout, HttpTransport transport, JsonMapper json) {
        this.apiKey = apiKey;
        this.baseUrl = stripSlash(baseUrl == null || baseUrl.isBlank() ? DEFAULT_BASE_URL : baseUrl);
        this.models = List.copyOf(models);
        this.effort = effort == null || effort.isBlank() ? null : effort.trim().toLowerCase(java.util.Locale.ROOT);
        this.fallbacks = fallbacks;
        this.timeout = timeout;
        this.transport = transport;
        this.json = json;
    }

    @Override
    public String id() {
        return "anthropic";
    }

    @Override
    public String label() {
        return "Anthropic";
    }

    @Override
    public List<String> models() {
        return models;
    }

    private boolean officialApi() {
        return DEFAULT_BASE_URL.equals(baseUrl);
    }

    @Override
    public ChatResponse chat(ChatRequest request, Consumer<String> onText, CallGuard guard) {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("x-api-key", apiKey);
        headers.put("anthropic-version", API_VERSION);
        if (usesFallbacks(request.model())) {
            headers.put("anthropic-beta", FALLBACK_BETA);
        }
        StreamReader reader = new StreamReader(onText);
        transport.post(URI.create(baseUrl + "/v1/messages"), headers, json.writeValueAsString(requestBody(request)),
                timeout, guard, reader::line);
        return reader.finish();
    }

    boolean usesFallbacks(String model) {
        return fallbacks && officialApi() && FALLBACK_MODELS.contains(model);
    }

    /** The Messages API request body. */
    ObjectNode requestBody(ChatRequest request) {
        ObjectNode body = json.createObjectNode();
        body.put("model", request.model());
        body.put("max_tokens", request.maxTokens());
        body.put("stream", true);
        ObjectNode system = body.putArray("system").addObject();
        system.put("type", "text");
        system.put("text", request.system());
        system.putObject("cache_control").put("type", "ephemeral");
        if (!request.tools().isEmpty()) {
            ArrayNode tools = body.putArray("tools");
            for (ToolSpec spec : request.tools()) {
                ObjectNode tool = tools.addObject();
                tool.put("name", spec.name());
                tool.put("description", spec.description());
                tool.set("input_schema", spec.schema());
                if (officialApi()) {
                    tool.put("eager_input_streaming", true);
                }
            }
        }
        if (effort != null && EFFORT_PREFIXES.stream().anyMatch(request.model()::startsWith)) {
            body.putObject("output_config").put("effort", effort);
        }
        if (usesFallbacks(request.model())) {
            body.put("fallbacks", "default");
        }
        ArrayNode messages = body.putArray("messages");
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
                    if (assistant.raw() != null && assistant.raw().isArray()) {
                        m.set("content", echo(assistant.raw()));
                    } else {
                        m.put("content", assistant.text());
                    }
                }
                case ChatMessage.ToolResults results -> {
                    ObjectNode m = messages.addObject();
                    m.put("role", "user");
                    ArrayNode content = m.putArray("content");
                    for (ChatMessage.ToolResult r : results.results()) {
                        ObjectNode block = content.addObject();
                        block.put("type", "tool_result");
                        block.put("tool_use_id", r.callId());
                        block.put("content", r.content());
                        if (r.error()) {
                            block.put("is_error", true);
                        }
                    }
                }
            }
        }
        return body;
    }

    /**
     * The content blocks of an answer as they go back in the next step: unchanged, except that blocks a
     * declined model produced before a refusal fallback switch point are left out (the API's rule), and
     * empty text blocks, which the API does not accept, are dropped.
     */
    ArrayNode echo(JsonNode content) {
        int boundary = lastFallback(content);
        ArrayNode out = json.createArrayNode();
        for (int i = 0; i < content.size(); i++) {
            JsonNode block = content.get(i);
            String type = block.path("type").asString("");
            if (i < boundary && !type.equals("text") && !type.equals("fallback")) {
                continue;
            }
            if (type.equals("text") && block.path("text").asString("").isEmpty()) {
                continue;
            }
            out.add(block);
        }
        return out;
    }

    private static int lastFallback(JsonNode content) {
        int boundary = -1;
        for (int i = 0; i < content.size(); i++) {
            if ("fallback".equals(content.get(i).path("type").asString(""))) {
                boundary = i;
            }
        }
        return boundary;
    }

    /** Reads the server-sent events of a streamed answer and puts the content blocks back together. */
    final class StreamReader {

        private final Consumer<String> onText;
        private final Map<Integer, ObjectNode> blocks = new TreeMap<>();
        private final Map<Integer, StringBuilder> partialJson = new TreeMap<>();
        private final StringBuilder text = new StringBuilder();
        private String stopReason;
        private long inputTokens;
        private long outputTokens;

        StreamReader(Consumer<String> onText) {
            this.onText = onText;
        }

        void line(String line) {
            if (!line.startsWith("data:")) {
                return; // "event:" names repeat the "type" field of the data; blank lines end an event
            }
            String data = line.substring(5).trim();
            if (data.isEmpty()) {
                return;
            }
            JsonNode event;
            try {
                event = json.readTree(data);
            } catch (JacksonException e) {
                throw new ProviderException(0, "The model provider sent an answer that could not be read", true);
            }
            switch (event.path("type").asString("")) {
                case "message_start" -> {
                    JsonNode usage = event.path("message").path("usage");
                    inputTokens = usage.path("input_tokens").asLong(0) + usage.path("cache_creation_input_tokens").asLong(0)
                            + usage.path("cache_read_input_tokens").asLong(0);
                    outputTokens = usage.path("output_tokens").asLong(0);
                }
                case "content_block_start" -> {
                    int index = event.path("index").asInt();
                    JsonNode start = event.path("content_block");
                    ObjectNode block = start.isObject() ? ((ObjectNode) start).deepCopy() : json.createObjectNode();
                    blocks.put(index, block);
                    if ("tool_use".equals(block.path("type").asString(""))) {
                        partialJson.put(index, new StringBuilder());
                    }
                }
                case "content_block_delta" -> delta(event.path("index").asInt(), event.path("delta"));
                case "content_block_stop" -> stop(event.path("index").asInt());
                case "message_delta" -> {
                    if (event.path("delta").hasNonNull("stop_reason")) {
                        stopReason = event.path("delta").path("stop_reason").asString();
                    }
                    if (event.path("usage").has("output_tokens")) {
                        outputTokens = event.path("usage").path("output_tokens").asLong(outputTokens);
                    }
                }
                case "error" -> {
                    String type = event.path("error").path("type").asString("");
                    throw switch (type) {
                        case "overloaded_error", "rate_limit_error" -> ProviderException.forStatus(429);
                        case "invalid_request_error" -> ProviderException.forStatus(400);
                        default -> ProviderException.forStatus(500);
                    };
                }
                default -> {
                    // message_stop, ping and event types added later
                }
            }
        }

        private void delta(int index, JsonNode delta) {
            ObjectNode block = blocks.get(index);
            if (block == null) {
                return;
            }
            switch (delta.path("type").asString("")) {
                case "text_delta" -> {
                    String piece = delta.path("text").asString("");
                    block.put("text", block.path("text").asString("") + piece);
                    text.append(piece);
                    onText.accept(piece);
                }
                case "thinking_delta" -> block.put("thinking", block.path("thinking").asString("") + delta.path("thinking").asString(""));
                case "signature_delta" -> block.put("signature", delta.path("signature").asString(""));
                case "input_json_delta" -> {
                    StringBuilder partial = partialJson.get(index);
                    if (partial != null) {
                        partial.append(delta.path("partial_json").asString(""));
                    }
                }
                default -> {
                    // citations and other deltas are not used here
                }
            }
        }

        private void stop(int index) {
            ObjectNode block = blocks.get(index);
            StringBuilder partial = partialJson.get(index);
            if (block == null || partial == null) {
                return;
            }
            String raw = partial.toString().trim();
            JsonNode input;
            try {
                input = raw.isEmpty() ? json.createObjectNode() : json.readTree(raw);
            } catch (JacksonException e) {
                input = null;
            }
            block.set("input", input != null && input.isObject() ? input : json.createObjectNode());
            block.put("_raw_input", raw);
            block.put("_valid_input", input != null && input.isObject());
        }

        ChatResponse finish() {
            ArrayNode content = json.createArrayNode();
            List<ToolCall> calls = new ArrayList<>();
            ArrayNode all = json.createArrayNode();
            blocks.values().forEach(all::add);
            int boundary = lastFallback(all);
            int position = 0;
            for (ObjectNode block : blocks.values()) {
                if ("tool_use".equals(block.path("type").asString(""))) {
                    String raw = block.path("_raw_input").asString("");
                    boolean valid = block.path("_valid_input").asBoolean(false);
                    block.remove("_raw_input");
                    block.remove("_valid_input");
                    // A tool call a declined model started before the fallback switch never runs
                    if (position > boundary) {
                        calls.add(new ToolCall(block.path("id").asString(), block.path("name").asString(),
                                valid ? block.get("input") : null, raw));
                    }
                }
                content.add(block);
                position++;
            }
            ChatResponse.StopReason reason = switch (stopReason == null ? "" : stopReason) {
                case "end_turn", "stop_sequence" -> ChatResponse.StopReason.END;
                case "tool_use" -> ChatResponse.StopReason.TOOL_USE;
                case "max_tokens", "model_context_window_exceeded" -> ChatResponse.StopReason.MAX_TOKENS;
                case "refusal" -> ChatResponse.StopReason.REFUSAL;
                default -> ChatResponse.StopReason.OTHER;
            };
            return new ChatResponse(text.toString(), calls, reason, inputTokens, outputTokens, content);
        }
    }

    static String stripSlash(String url) {
        String u = url.trim();
        while (u.endsWith("/")) {
            u = u.substring(0, u.length() - 1);
        }
        return u;
    }
}
