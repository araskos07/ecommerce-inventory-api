package com.araskos.ecommerce.assistant;

import com.araskos.ecommerce.assistant.provider.CallGuard;
import com.araskos.ecommerce.assistant.provider.ChatProvider;
import com.araskos.ecommerce.assistant.provider.ChatRequest;
import com.araskos.ecommerce.assistant.provider.ChatResponse;
import com.araskos.ecommerce.assistant.provider.ProviderException;
import com.araskos.ecommerce.assistant.provider.ToolCall;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * A fake model for tests: each call runs the next scripted step, which sees the full request (tools offered,
 * earlier tool results) and returns text or tool calls. No network, no real model.
 */
public class ScriptedProvider implements ChatProvider {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final List<Function<ChatRequest, ChatResponse>> steps = new ArrayList<>();
    private final List<ChatRequest> requests = new ArrayList<>();
    private final List<ChatRequest> checks = new ArrayList<>();
    private Function<ChatRequest, ChatResponse> topicCheck = r -> text("{\"on_topic\": true}");
    private Function<ChatRequest, ChatResponse> answerCheck = r -> text("{\"in_scope\": true}");

    @Override
    public String id() {
        return "script";
    }

    @Override
    public String label() {
        return "Test";
    }

    @Override
    public List<String> models() {
        return List.of("scripted");
    }

    @SafeVarargs
    public final synchronized void plan(Function<ChatRequest, ChatResponse>... next) {
        steps.clear();
        requests.clear();
        checks.clear();
        topicCheck = r -> text("{\"on_topic\": true}");
        answerCheck = r -> text("{\"in_scope\": true}");
        steps.addAll(List.of(next));
    }

    /** How the topic check (a tool-less call with the classification prompt) is answered until the next plan. */
    public synchronized void topicCheck(Function<ChatRequest, ChatResponse> answer) {
        topicCheck = answer;
    }

    /** How the answer check (a tool-less call with the answer classification prompt) is answered until the next plan. */
    public synchronized void answerCheck(Function<ChatRequest, ChatResponse> answer) {
        answerCheck = answer;
    }

    /** Every classification call, question and answer checks, in order. */
    public synchronized List<ChatRequest> checks() {
        return List.copyOf(checks);
    }

    public synchronized List<ChatRequest> requests() {
        return List.copyOf(requests);
    }

    @Override
    public ChatResponse chat(ChatRequest request, Consumer<String> onText, CallGuard guard) {
        Function<ChatRequest, ChatResponse> step;
        synchronized (this) {
            if (request.tools().isEmpty() && request.system().contains("on_topic")) {
                checks.add(request);
                return topicCheck.apply(request);
            }
            if (request.tools().isEmpty() && request.system().contains("in_scope")) {
                checks.add(request);
                return answerCheck.apply(request);
            }
            requests.add(request);
            step = steps.isEmpty() ? r -> text("No more script.") : steps.removeFirst();
        }
        ChatResponse response;
        try {
            response = step.apply(request);
        } catch (PartialFailure failure) {
            // Part of the answer streamed, then the connection broke (or the person pressed Stop)
            onText.accept(failure.streamed);
            throw new ProviderException(0, "The model provider could not be reached", true);
        }
        if (!response.text().isEmpty()) {
            onText.accept(response.text());
        }
        return response;
    }

    /** Thrown by a step: streams {@code streamed} and then fails like a broken connection. */
    public static final class PartialFailure extends RuntimeException {
        private final String streamed;

        public PartialFailure(String streamed) {
            super("partial", null, false, false);
            this.streamed = streamed;
        }
    }

    public static ChatResponse text(String text) {
        return new ChatResponse(text, List.of(), ChatResponse.StopReason.END, 100, 20, null);
    }

    /** The provider declined (a refusal stop reason). */
    public static ChatResponse declined() {
        return new ChatResponse("", List.of(), ChatResponse.StopReason.REFUSAL, 100, 0, null);
    }

    public static ChatResponse calls(ToolCall... calls) {
        return new ChatResponse("", List.of(calls), ChatResponse.StopReason.TOOL_USE, 100, 20, null);
    }

    public static ToolCall call(String id, String name, String argumentsJson) {
        return new ToolCall(id, name, JSON.readTree(argumentsJson), argumentsJson);
    }
}
