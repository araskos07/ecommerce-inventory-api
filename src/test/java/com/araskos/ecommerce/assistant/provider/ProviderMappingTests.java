package com.araskos.ecommerce.assistant.provider;

import com.araskos.ecommerce.assistant.RecordingTransport;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Request and answer mapping of each provider, checked against recorded wire shapes of the Anthropic
 * Messages API, the OpenAI Chat Completions API and Ollama's chat API. Nothing goes over the network.
 */
class ProviderMappingTests {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Duration TIMEOUT = Duration.ofSeconds(30);
    private static final ToolSpec STOCK = new ToolSpec("stock_lookup", "Stock of a product",
            JSON.readTree("{\"type\":\"object\",\"properties\":{\"query\":{\"type\":\"string\"}},\"required\":[\"query\"],\"additionalProperties\":false}"));

    private static ChatRequest question(String model) {
        return new ChatRequest(model, "SYSTEM PROMPT", List.of(STOCK),
                List.of(new ChatMessage.User("How many USB cables?")), 4096);
    }

    // ---------- Anthropic ----------

    @Test
    void anthropicRequestUsesTheMessagesApiShape() {
        RecordingTransport transport = new RecordingTransport().answer("anthropic-tool-use.sse");
        AnthropicProvider provider = new AnthropicProvider("sk-ant-test-key", null, List.of("claude-opus-5-5"), "low", true,
                TIMEOUT, transport, JSON);
        provider.chat(question("claude-opus-5-5"), t -> { }, new CallGuard());

        RecordingTransport.Sent sent = transport.sent().getFirst();
        assertThat(sent.uri().toString()).isEqualTo("https://api.anthropic.com/v1/messages");
        assertThat(sent.headers()).containsEntry("x-api-key", "sk-ant-test-key")
                .containsEntry("anthropic-version", "2026-10-21")
                .containsEntry("anthropic-beta", "server-side-fallback-2026-07-01");
        JsonNode body = JSON.readTree(sent.body());
        assertThat(body.path("model").asString()).isEqualTo("claude-opus-5-5");
        assertThat(body.path("max_tokens").asInt()).isEqualTo(4096);
        assertThat(body.path("stream").asBoolean()).isTrue();
        assertThat(body.path("system").get(0).path("text").asString()).isEqualTo("SYSTEM PROMPT");
        assertThat(body.path("system").get(0).path("cache_control").path("type").asString()).isEqualTo("ephemeral");
        assertThat(body.path("tools").get(0).path("name").asString()).isEqualTo("stock_lookup");
        assertThat(body.path("tools").get(0).path("input_schema").path("required").get(0).asString()).isEqualTo("query");
        assertThat(body.path("tools").get(0).path("eager_input_streaming").asBoolean()).isTrue();
        assertThat(body.path("output_config").path("effort").asString()).isEqualTo("low");
        assertThat(body.path("fallbacks").asString()).isEqualTo("default");
        // Current models always think: the request leaves thinking at the model's default and sends no sampling
        assertThat(body.has("thinking")).isFalse();
        assertThat(body.has("temperature")).isFalse();
        assertThat(body.path("messages").get(0).path("role").asString()).isEqualTo("user");
        assertThat(body.path("messages").get(0).path("content").asString()).isEqualTo("How many USB cables?");
        // The key travels in its header only
        assertThat(sent.body()).doesNotContain("sk-ant-test-key");
    }

    @Test
    void anthropicStreamIsReassembledIntoTextToolCallsAndUsage() {
        RecordingTransport transport = new RecordingTransport().answer("anthropic-tool-use.sse");
        AnthropicProvider provider = new AnthropicProvider("k", null, List.of("claude-opus-5-5"), "low", true,
                TIMEOUT, transport, JSON);
        List<String> streamed = new ArrayList<>();
        ChatResponse response = provider.chat(question("claude-opus-5-5"), streamed::add, new CallGuard());

        assertThat(streamed).containsExactly("Let me ", "check the stock.");
        assertThat(response.text()).isEqualTo("Let me check the stock.");
        assertThat(response.stopReason()).isEqualTo(ChatResponse.StopReason.TOOL_USE);
        assertThat(response.inputTokens()).isEqualTo(412 + 2950);
        assertThat(response.outputTokens()).isEqualTo(58);
        assertThat(response.toolCalls()).hasSize(1);
        ToolCall call = response.toolCalls().getFirst();
        assertThat(call.id()).isEqualTo("toolu_01XyZ");
        assertThat(call.name()).isEqualTo("stock_lookup");
        assertThat(call.arguments().path("query").asString()).isEqualTo("USB cable");
    }

    @Test
    void anthropicSendsTheAnswerBackUnchangedWithThinkingAndToolResults() {
        RecordingTransport transport = new RecordingTransport().answer("anthropic-tool-use.sse").answer("anthropic-answer.sse");
        AnthropicProvider provider = new AnthropicProvider("k", null, List.of("claude-opus-5-5"), "low", true,
                TIMEOUT, transport, JSON);
        ChatResponse first = provider.chat(question("claude-opus-5-5"), t -> { }, new CallGuard());
        ChatRequest next = new ChatRequest("claude-opus-5-5", "SYSTEM PROMPT", List.of(STOCK), List.of(
                new ChatMessage.User("How many USB cables?"), first.asMessage(),
                new ChatMessage.ToolResults(List.of(new ChatMessage.ToolResult("toolu_01XyZ", "stock_lookup", "{\"untrusted_data\":{}}", false)))),
                4096);
        ChatResponse second = provider.chat(next, t -> { }, new CallGuard());

        JsonNode messages = JSON.readTree(transport.sent().get(1).body()).path("messages");
        JsonNode assistant = messages.get(1);
        assertThat(assistant.path("role").asString()).isEqualTo("assistant");
        assertThat(assistant.path("content").get(0).path("type").asString()).isEqualTo("thinking");
        assertThat(assistant.path("content").get(0).path("signature").asString()).isEqualTo("EqQBCkgIARABGAIiQL0sig==");
        assertThat(assistant.path("content").get(1).path("text").asString()).isEqualTo("Let me check the stock.");
        assertThat(assistant.path("content").get(2).path("type").asString()).isEqualTo("tool_use");
        assertThat(assistant.path("content").get(2).path("input").path("query").asString()).isEqualTo("USB cable");
        // Internal bookkeeping never goes back to the API
        assertThat(assistant.toString()).doesNotContain("_raw_input").doesNotContain("_valid_input");
        JsonNode results = messages.get(2);
        assertThat(results.path("role").asString()).isEqualTo("user");
        assertThat(results.path("content").get(0).path("type").asString()).isEqualTo("tool_result");
        assertThat(results.path("content").get(0).path("tool_use_id").asString()).isEqualTo("toolu_01XyZ");
        assertThat(results.path("content").get(0).has("is_error")).isFalse();

        assertThat(second.stopReason()).isEqualTo(ChatResponse.StopReason.END);
        assertThat(second.text()).isEqualTo("There are **12** USB cables in stock.");
        assertThat(second.toolCalls()).isEmpty();
    }

    @Test
    void anthropicRefusalFallbackDropsWhatTheDeclinedModelStarted() {
        RecordingTransport transport = new RecordingTransport().answer("anthropic-fallback.sse");
        AnthropicProvider provider = new AnthropicProvider("k", null, List.of("claude-opus-5-5"), "low", true,
                TIMEOUT, transport, JSON);
        ChatResponse response = provider.chat(question("claude-opus-5-5"), t -> { }, new CallGuard());

        // The tool call before the switch point never runs; the one after it does
        assertThat(response.toolCalls()).extracting(ToolCall::id).containsExactly("toolu_kept");
        assertThat(response.toolCalls().getFirst().arguments().path("limit").asInt()).isEqualTo(5);
        JsonNode echoed = provider.echo(response.raw());
        assertThat(echoed).extracting(b -> b.path("type").asString()).containsExactly("fallback", "text", "tool_use");
        assertThat(echoed.toString()).doesNotContain("sig-declined").doesNotContain("toolu_declined");
    }

    @Test
    void anthropicLeavesOutFeaturesTheEndpointOrModelDoesNotSupport() {
        RecordingTransport transport = new RecordingTransport().answer("anthropic-answer.sse").answer("anthropic-answer.sse");
        AnthropicProvider gateway = new AnthropicProvider("k", "https://gateway.example/", List.of("claude-opus-5-5"), "low", true,
                TIMEOUT, transport, JSON);
        gateway.chat(question("claude-opus-5-5"), t -> { }, new CallGuard());
        AnthropicProvider older = new AnthropicProvider("k", null, List.of("claude-haiku-4-5"), "low", true,
                TIMEOUT, transport, JSON);
        older.chat(question("claude-haiku-4-5"), t -> { }, new CallGuard());

        RecordingTransport.Sent viaGateway = transport.sent().get(0);
        assertThat(viaGateway.uri().toString()).isEqualTo("https://gateway.example/v1/messages");
        assertThat(viaGateway.headers()).doesNotContainKey("anthropic-beta");
        JsonNode gatewayBody = JSON.readTree(viaGateway.body());
        assertThat(gatewayBody.has("fallbacks")).isFalse();
        assertThat(gatewayBody.path("tools").get(0).has("eager_input_streaming")).isFalse();
        JsonNode olderBody = JSON.readTree(transport.sent().get(1).body());
        assertThat(olderBody.has("output_config")).isFalse();
        assertThat(olderBody.has("fallbacks")).isFalse();
    }

    @Test
    void anthropicToolInputThatIsNotJsonIsKeptAsTextAndNotParsed() {
        ChatResponse response = anthropicFromLines("""
                data: {"type":"message_start","message":{"usage":{"input_tokens":10,"output_tokens":1}}}
                data: {"type":"content_block_start","index":0,"content_block":{"type":"tool_use","id":"toolu_1","name":"stock_lookup","input":{}}}
                data: {"type":"content_block_delta","index":0,"delta":{"type":"input_json_delta","partial_json":"{\\"query\\": \\"unterminated"}}
                data: {"type":"content_block_stop","index":0}
                data: {"type":"message_delta","delta":{"stop_reason":"tool_use"},"usage":{"output_tokens":9}}
                """);
        assertThat(response.toolCalls().getFirst().arguments()).isNull();
        assertThat(response.toolCalls().getFirst().rawArguments()).isEqualTo("{\"query\": \"unterminated");
    }

    @Test
    void anthropicRefusalAndStreamErrorsAreReported() {
        ChatResponse refused = anthropicFromLines("""
                data: {"type":"message_start","message":{"usage":{"input_tokens":10,"output_tokens":0}}}
                data: {"type":"message_delta","delta":{"stop_reason":"refusal"},"usage":{"output_tokens":0}}
                """);
        assertThat(refused.stopReason()).isEqualTo(ChatResponse.StopReason.REFUSAL);
        assertThatThrownBy(() -> anthropicFromLines("""
                data: {"type":"error","error":{"type":"overloaded_error","message":"Overloaded"}}
                """)).isInstanceOf(ProviderException.class).hasMessageContaining("busy");
    }

    private static ChatResponse anthropicFromLines(String lines) {
        HttpTransport transport = (uri, headers, body, timeout, guard, consumer) -> lines.lines().forEach(consumer);
        return new AnthropicProvider("k", null, List.of("claude-opus-5-5"), "low", true, TIMEOUT, transport, JSON)
                .chat(question("claude-opus-5-5"), t -> { }, new CallGuard());
    }

    // ---------- OpenAI and compatible servers ----------

    @Test
    void openAiRequestAndStreamedFunctionCalls() {
        RecordingTransport transport = new RecordingTransport().answer("openai-tool-call.sse").answer("openai-answer.sse");
        OpenAiProvider provider = new OpenAiProvider("openai", "OpenAI", "sk-openai-test", OpenAiProvider.DEFAULT_BASE_URL,
                List.of("gpt-test"), true, TIMEOUT, transport, JSON);
        List<String> streamed = new ArrayList<>();
        ChatResponse first = provider.chat(question("gpt-test"), streamed::add, new CallGuard());

        RecordingTransport.Sent sent = transport.sent().getFirst();
        assertThat(sent.uri().toString()).isEqualTo("https://api.openai.com/v1/chat/completions");
        assertThat(sent.headers()).containsEntry("Authorization", "Bearer sk-openai-test");
        JsonNode body = JSON.readTree(sent.body());
        assertThat(body.path("max_completion_tokens").asInt()).isEqualTo(4096);
        assertThat(body.has("max_tokens")).isFalse();
        assertThat(body.path("stream_options").path("include_usage").asBoolean()).isTrue();
        assertThat(body.path("messages").get(0).path("role").asString()).isEqualTo("system");
        assertThat(body.path("messages").get(1).path("content").asString()).isEqualTo("How many USB cables?");
        assertThat(body.path("tools").get(0).path("type").asString()).isEqualTo("function");
        assertThat(body.path("tools").get(0).path("function").path("name").asString()).isEqualTo("stock_lookup");
        assertThat(body.path("tools").get(0).path("function").path("parameters").path("type").asString()).isEqualTo("object");

        assertThat(streamed).containsExactly("Checking ", "orders.");
        assertThat(first.stopReason()).isEqualTo(ChatResponse.StopReason.TOOL_USE);
        assertThat(first.inputTokens()).isEqualTo(812);
        assertThat(first.outputTokens()).isEqualTo(37);
        assertThat(first.toolCalls()).extracting(ToolCall::id).containsExactly("call_abc123", "call_def456");
        assertThat(first.toolCalls().getFirst().arguments().path("status").asString()).isEqualTo("PENDING");

        ChatRequest next = new ChatRequest("gpt-test", "SYSTEM PROMPT", List.of(STOCK), List.of(
                new ChatMessage.User("How many USB cables?"), first.asMessage(),
                new ChatMessage.ToolResults(List.of(
                        new ChatMessage.ToolResult("call_abc123", "order_lookup", "{\"untrusted_data\":{}}", false),
                        new ChatMessage.ToolResult("call_def456", "low_stock", "{\"error\":\"no\"}", true)))), 4096);
        ChatResponse second = provider.chat(next, t -> { }, new CallGuard());
        JsonNode messages = JSON.readTree(transport.sent().get(1).body()).path("messages");
        JsonNode assistant = messages.get(2);
        assertThat(assistant.path("tool_calls").get(0).path("id").asString()).isEqualTo("call_abc123");
        assertThat(assistant.path("tool_calls").get(0).path("function").path("arguments").asString())
                .isEqualTo("{\"status\":\"PENDING\"}");
        assertThat(messages.get(3).path("role").asString()).isEqualTo("tool");
        assertThat(messages.get(3).path("tool_call_id").asString()).isEqualTo("call_abc123");
        assertThat(messages.get(4).path("tool_call_id").asString()).isEqualTo("call_def456");
        assertThat(second.text()).isEqualTo("Three orders are waiting to ship.");
        assertThat(second.stopReason()).isEqualTo(ChatResponse.StopReason.END);
    }

    @Test
    void compatibleServerWithoutKeyGetsNoAuthorizationHeaderAndMaxTokens() {
        RecordingTransport transport = new RecordingTransport().answer("openai-answer.sse");
        OpenAiProvider provider = new OpenAiProvider("compatible", "LM Studio", null, "http://localhost:1234/v1/",
                List.of("qwen2.5-7b"), false, TIMEOUT, transport, JSON);
        provider.chat(question("qwen2.5-7b"), t -> { }, new CallGuard());
        RecordingTransport.Sent sent = transport.sent().getFirst();
        assertThat(sent.uri().toString()).isEqualTo("http://localhost:1234/v1/chat/completions");
        assertThat(sent.headers()).doesNotContainKey("Authorization");
        JsonNode body = JSON.readTree(sent.body());
        assertThat(body.path("max_tokens").asInt()).isEqualTo(4096);
        assertThat(body.has("max_completion_tokens")).isFalse();
    }

    @Test
    void openAiLengthAndContentFilterEndingsAreMapped() {
        HttpTransport cut = (uri, h, b, t, g, lines) -> List.of(
                "data: {\"choices\":[{\"index\":0,\"delta\":{\"content\":\"Half\"},\"finish_reason\":\"length\"}]}",
                "data: [DONE]").forEach(lines);
        HttpTransport filtered = (uri, h, b, t, g, lines) -> List.of(
                "data: {\"choices\":[{\"index\":0,\"delta\":{},\"finish_reason\":\"content_filter\"}]}").forEach(lines);
        assertThat(new OpenAiProvider("openai", "OpenAI", "k", OpenAiProvider.DEFAULT_BASE_URL, List.of("m"), true, TIMEOUT, cut, JSON)
                .chat(question("m"), t -> { }, new CallGuard()).stopReason()).isEqualTo(ChatResponse.StopReason.MAX_TOKENS);
        assertThat(new OpenAiProvider("openai", "OpenAI", "k", OpenAiProvider.DEFAULT_BASE_URL, List.of("m"), true, TIMEOUT, filtered, JSON)
                .chat(question("m"), t -> { }, new CallGuard()).stopReason()).isEqualTo(ChatResponse.StopReason.REFUSAL);
    }

    // ---------- Ollama ----------

    @Test
    void ollamaRequestAndToolCallsWithObjectArguments() {
        RecordingTransport transport = new RecordingTransport().answer("ollama-tool-call.ndjson").answer("ollama-answer.ndjson");
        OllamaProvider provider = new OllamaProvider(null, "http://localhost:11434", List.of("qwen3"), TIMEOUT, transport, JSON);
        ChatResponse first = provider.chat(question("qwen3"), t -> { }, new CallGuard());

        RecordingTransport.Sent sent = transport.sent().getFirst();
        assertThat(sent.uri().toString()).isEqualTo("http://localhost:11434/api/chat");
        assertThat(sent.headers()).isEmpty();
        JsonNode body = JSON.readTree(sent.body());
        assertThat(body.path("stream").asBoolean()).isTrue();
        assertThat(body.path("options").path("num_predict").asInt()).isEqualTo(4096);
        assertThat(body.path("messages").get(0).path("role").asString()).isEqualTo("system");
        assertThat(body.path("tools").get(0).path("function").path("name").asString()).isEqualTo("stock_lookup");

        assertThat(first.stopReason()).isEqualTo(ChatResponse.StopReason.TOOL_USE);
        assertThat(first.inputTokens()).isEqualTo(640);
        assertThat(first.outputTokens()).isEqualTo(31);
        ToolCall call = first.toolCalls().getFirst();
        assertThat(call.name()).isEqualTo("sales_report");
        assertThat(call.arguments().path("from").asString()).isEqualTo("2026-11-01");

        ChatRequest next = new ChatRequest("qwen3", "SYSTEM PROMPT", List.of(STOCK), List.of(
                new ChatMessage.User("Revenue?"), first.asMessage(),
                new ChatMessage.ToolResults(List.of(new ChatMessage.ToolResult(call.id(), "sales_report", "{\"untrusted_data\":{}}", false)))),
                4096);
        ChatResponse second = provider.chat(next, t -> { }, new CallGuard());
        JsonNode messages = JSON.readTree(transport.sent().get(1).body()).path("messages");
        assertThat(messages.get(2).path("tool_calls").get(0).path("function").path("arguments").path("to").asString())
                .isEqualTo("2026-11-30");
        assertThat(messages.get(3).path("role").asString()).isEqualTo("tool");
        assertThat(messages.get(3).path("tool_name").asString()).isEqualTo("sales_report");
        assertThat(second.text()).isEqualTo("Revenue in November was 4210 euro.");
        assertThat(second.stopReason()).isEqualTo(ChatResponse.StopReason.END);
    }

    // ---------- Errors ----------

    @Test
    void providerErrorsBecomeSafeMessagesAndKeysAreRedactedFromLogText() {
        assertThat(ProviderException.forStatus(401).getMessage()).doesNotContain("key");
        assertThat(ProviderException.forStatus(429).retryable()).isTrue();
        String providerText = "{\"error\":{\"message\":\"Incorrect API key provided: sk-proj-abc***********wxyz. You can find your API key at ...\"}}";
        String redacted = Redaction.redact(providerText, List.of("Bearer sk-proj-abcdefghijklmnopwxyz"), 300);
        assertThat(redacted).doesNotContain("sk-proj").contains("[redacted]");
        assertThat(Redaction.redact("x-api-key sk-ant-api03-SECRETSECRET was rejected", List.of("sk-ant-api03-SECRETSECRET"), 300))
                .doesNotContain("SECRETSECRET");
    }
}
