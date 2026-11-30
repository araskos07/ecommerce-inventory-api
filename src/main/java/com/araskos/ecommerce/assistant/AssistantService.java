package com.araskos.ecommerce.assistant;

import com.araskos.ecommerce.assistant.provider.CallGuard;
import com.araskos.ecommerce.assistant.provider.ChatMessage;
import com.araskos.ecommerce.assistant.provider.ChatRequest;
import com.araskos.ecommerce.assistant.provider.ChatResponse;
import com.araskos.ecommerce.assistant.provider.ProviderException;
import com.araskos.ecommerce.assistant.provider.ToolCall;
import com.araskos.ecommerce.assistant.provider.ToolSpec;
import com.araskos.ecommerce.assistant.tool.Caller;
import com.araskos.ecommerce.assistant.tool.Clip;
import com.araskos.ecommerce.assistant.tool.ToolRegistry;
import com.araskos.ecommerce.audit.AuditService;
import com.araskos.ecommerce.throttle.CounterStore;
import com.araskos.ecommerce.web.RateLimiter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Answers one question: checks the limits, then runs the model and tool loop for the signed-in person and
 * streams what happens to an {@link AnswerSink}.
 * <p>
 * The loop makes at most {@code maxSteps} model calls and {@code maxToolCalls} tool calls. Every tool runs
 * with the person's own identity and permissions, captured when the question arrived (see
 * {@link ToolRegistry}). Tokens are counted after each
 * model call and the budgets are checked again before the next one, so a question can overshoot a budget by
 * at most one model call. Only token counts and one audit entry (model, tools used, outcome; never the
 * question or the answer) are kept.
 */
@Service
public class AssistantService {

    private static final Logger log = LoggerFactory.getLogger(AssistantService.class);
    static final int MAX_HISTORY_TURNS = 12;
    static final int MAX_HISTORY_TURN_CHARS = 4000;

    /** Receives the events of one answer, in order. */
    public interface AnswerSink {
        void event(String name, Map<String, ?> data);
    }

    /** One earlier message of the conversation, kept by the browser only. */
    public record Turn(String role, String text) {
    }

    public record Question(String question, String model, List<Turn> history) {
    }

    /** A question that passed every check and holds this person's slot until it ends. */
    public record Ticket(Caller caller, String modelId, ModelCatalog.Selected selected, String question,
                         List<ChatMessage> history) {
        public long userId() {
            return caller.userId();
        }
    }

    private final AssistantProperties properties;
    private final ModelCatalog catalog;
    private final ToolRegistry tools;
    private final AssistantUsage usage;
    private final AuditService audit;
    private final TransactionTemplate tx;
    private final RateLimiter rateLimiter;
    private final Set<Long> answering = ConcurrentHashMap.newKeySet();

    public AssistantService(AssistantProperties properties, ModelCatalog catalog, ToolRegistry tools,
                            AssistantUsage usage, AuditService audit, PlatformTransactionManager transactionManager,
                            CounterStore counters) {
        this.properties = properties;
        this.catalog = catalog;
        this.tools = tools;
        this.usage = usage;
        this.audit = audit;
        this.tx = new TransactionTemplate(transactionManager);
        this.rateLimiter = new RateLimiter(Math.max(1, properties.requestsPerMinute()), Clock.systemUTC(), counters, 1);
    }

    public ModelCatalog catalog() {
        return catalog;
    }

    public long remainingToday(long userId) {
        long mine = properties.dailyTokensPerUser() - usage.usedToday(userId);
        long everyone = properties.dailyTokensTotal() - usage.usedTodayByEveryone();
        return Math.max(0, Math.min(mine, everyone));
    }

    /**
     * Checks everything that can be checked before the answer starts streaming, in a fixed order: the
     * assistant is available, the question is valid, the model is allowed, the person is within the request
     * rate, has no other answer running and has budget left. Takes the person's answering slot; the caller
     * must hand the ticket to {@link #answer} or {@link #release}.
     */
    public Ticket admit(Caller caller, Question q) {
        long userId = caller.userId();
        ModelCatalog.State state = catalog.state();
        if (state != ModelCatalog.State.AVAILABLE) {
            throw AssistantException.notAvailable(state);
        }
        String question = q.question() == null ? "" : q.question().strip();
        if (question.isEmpty()) {
            throw new AssistantException(HttpStatus.BAD_REQUEST, "empty", "Type a question first");
        }
        if (question.length() > properties.maxQuestionChars()) {
            throw new AssistantException(HttpStatus.BAD_REQUEST, "too_long",
                    "Questions can be at most " + properties.maxQuestionChars() + " characters");
        }
        String modelId = q.model() == null || q.model().isBlank() ? catalog.defaultModel() : q.model().trim();
        ModelCatalog.Selected selected = catalog.find(modelId)
                .orElseThrow(() -> new AssistantException(HttpStatus.BAD_REQUEST, "unknown_model",
                        "This model is not available. Choose another one."));
        if (!rateLimiter.allow("assistant:" + userId)) {
            throw new AssistantException(HttpStatus.TOO_MANY_REQUESTS, "rate_limited",
                    "Too many questions in a short time. Wait a minute and try again.");
        }
        if (remainingToday(userId) <= 0) {
            throw new AssistantException(HttpStatus.TOO_MANY_REQUESTS, "budget",
                    "The assistant's daily limit is used up. It is available again tomorrow.");
        }
        if (!answering.add(userId)) {
            throw new AssistantException(HttpStatus.TOO_MANY_REQUESTS, "busy",
                    "Wait for the current answer to finish first.");
        }
        return new Ticket(caller, modelId, selected, question, history(q.history()));
    }

    public void release(Ticket ticket) {
        answering.remove(ticket.userId());
    }

    /**
     * Earlier messages sent by the browser: the newest ones that fit the size limit, starting with a question
     * and alternating between the person and the assistant.
     */
    List<ChatMessage> history(List<Turn> turns) {
        if (turns == null || turns.isEmpty()) {
            return List.of();
        }
        List<Turn> kept = new ArrayList<>();
        int chars = 0;
        List<Turn> recent = turns.subList(Math.max(0, turns.size() - MAX_HISTORY_TURNS), turns.size());
        for (int i = recent.size() - 1; i >= 0; i--) {
            Turn t = recent.get(i);
            if (t == null || t.text() == null || t.text().isBlank()
                    || !("user".equals(t.role()) || "assistant".equals(t.role()))) {
                continue;
            }
            String text = Clip.text(t.text(), MAX_HISTORY_TURN_CHARS);
            if (chars + text.length() > properties.maxHistoryChars()) {
                break;
            }
            chars += text.length();
            kept.addFirst(new Turn(t.role(), text));
        }
        List<ChatMessage> out = new ArrayList<>();
        String lastRole = null;
        for (Turn t : kept) {
            if (lastRole == null && !"user".equals(t.role())) {
                continue;
            }
            if (t.role().equals(lastRole)) {
                ChatMessage previous = out.removeLast();
                String joined = (previous instanceof ChatMessage.User u ? u.text() : ((ChatMessage.Assistant) previous).text())
                        + "\n\n" + t.text();
                out.add("user".equals(t.role()) ? new ChatMessage.User(joined) : ChatMessage.Assistant.text(joined));
            } else {
                out.add("user".equals(t.role()) ? new ChatMessage.User(t.text()) : ChatMessage.Assistant.text(t.text()));
            }
            lastRole = t.role();
        }
        // The new question follows, so the history has to end with an answer
        while (!out.isEmpty() && out.getLast() instanceof ChatMessage.User) {
            out.removeLast();
        }
        return out;
    }

    /**
     * Runs the answer on the current thread. Tools are checked against the caller captured in the ticket and
     * only run while this thread carries that caller's security context. Always ends with a "done" or an
     * "error" event and releases the person's slot.
     */
    public void answer(Ticket ticket, AnswerSink sink, CallGuard guard) {
        long userId = ticket.userId();
        String modelId = ticket.modelId();
        Set<String> used = new LinkedHashSet<>();
        long inputTokens = 0;
        long outputTokens = 0;
        String outcome = "answered";
        try {
            usage.countQuestion(userId, modelId);
            List<ToolSpec> specs = tools.specsFor(ticket.caller());
            List<ChatMessage> messages = new ArrayList<>(ticket.history());
            messages.add(new ChatMessage.User("Today is " + AssistantUsage.today() + ".\n\n" + ticket.question()));
            sink.event("start", Map.of("model", modelId));
            int toolCalls = 0;
            for (int step = 1; step <= properties.maxSteps(); step++) {
                if (guard.cancelled()) {
                    outcome = "stopped";
                    break;
                }
                if (step > 1 && remainingToday(userId) <= 0) {
                    sink.event("notice", Map.of("code", "budget"));
                    outcome = "budget";
                    break;
                }
                ChatRequest request = new ChatRequest(ticket.selected().model(), AssistantPrompt.SYSTEM, specs, messages,
                        properties.maxOutputTokens());
                long[] streamed = {0};
                ChatResponse response;
                try {
                    response = ticket.selected().provider().chat(request, text -> {
                        streamed[0] += text.length();
                        sink.event("delta", Map.of("text", text));
                    }, guard);
                } catch (RuntimeException e) {
                    // The provider bills a call that breaks off or is stopped too, but reports no usage for it:
                    // count a generous estimate, so stopping answers cannot be used to get around the budgets
                    long in = estimateTokens(request);
                    long out = estimateTokens(streamed[0]);
                    inputTokens += in;
                    outputTokens += out;
                    usage.countTokens(userId, modelId, in, out);
                    throw e;
                }
                inputTokens += response.inputTokens();
                outputTokens += response.outputTokens();
                usage.countTokens(userId, modelId, response.inputTokens(), response.outputTokens());
                if (response.stopReason() == ChatResponse.StopReason.REFUSAL) {
                    sink.event("notice", Map.of("code", "refused"));
                    outcome = "refused";
                    break;
                }
                if (response.stopReason() == ChatResponse.StopReason.MAX_TOKENS) {
                    // A cut-off answer may hold incomplete tool calls: they never run
                    sink.event("notice", Map.of("code", "cut_off"));
                    outcome = "cut_off";
                    break;
                }
                if (response.toolCalls().isEmpty()) {
                    break;
                }
                if (step == properties.maxSteps()) {
                    sink.event("notice", Map.of("code", "step_limit"));
                    outcome = "step_limit";
                    break;
                }
                messages.add(response.asMessage());
                List<ChatMessage.ToolResult> results = new ArrayList<>();
                for (ToolCall call : response.toolCalls()) {
                    if (toolCalls >= properties.maxToolCalls()) {
                        results.add(new ChatMessage.ToolResult(call.id(), call.name(),
                                "{\"error\":\"The tool call limit for this question is reached. Answer with what you have.\"}", true));
                        continue;
                    }
                    toolCalls++;
                    ToolRegistry.Outcome result = tools.execute(call, ticket.caller(), properties.maxToolResultChars());
                    results.add(result.result());
                    if (result.ran()) {
                        used.add(call.name());
                    }
                    sink.event("tool", Map.of("name", Clip.text(call.name(), 60), "allowed", result.allowed(), "ok", result.ran()));
                }
                messages.add(new ChatMessage.ToolResults(results));
            }
            Map<String, Object> done = new LinkedHashMap<>();
            done.put("inputTokens", inputTokens);
            done.put("outputTokens", outputTokens);
            done.put("remainingToday", remainingToday(userId));
            sink.event("done", done);
        } catch (ProviderException e) {
            outcome = guard.cancelled() ? "stopped" : "provider_error";
            usage.countFailure(userId, modelId);
            sink.event("error", Map.of("code", guard.cancelled() ? "stopped" : "provider", "message", e.getMessage()));
        } catch (RuntimeException e) {
            outcome = "failed";
            log.error("Assistant answer failed", e);
            usage.countFailure(userId, modelId);
            sink.event("error", Map.of("code", "internal", "message", "Something went wrong on our side. Please try again."));
        } finally {
            answering.remove(userId);
            record(modelId, used, inputTokens + outputTokens, outcome);
        }
    }

    /** About one token per three characters: more than real tokenizers use for this kind of text. */
    static long estimateTokens(long chars) {
        return chars <= 0 ? 0 : chars / 3 + 1;
    }

    static long estimateTokens(ChatRequest request) {
        long chars = request.system().length();
        for (ToolSpec spec : request.tools()) {
            chars += spec.name().length() + spec.description().length() + spec.schema().toString().length();
        }
        for (ChatMessage message : request.messages()) {
            chars += switch (message) {
                case ChatMessage.User user -> user.text().length();
                case ChatMessage.Assistant assistant -> assistant.raw() != null
                        ? assistant.raw().toString().length() : assistant.text().length();
                case ChatMessage.ToolResults results -> results.results().stream().mapToLong(r -> r.content().length()).sum();
            };
        }
        return estimateTokens(chars);
    }

    private void record(String modelId, Set<String> used, long tokens, String outcome) {
        String details = "Model %s; tools: %s; %d tokens; %s".formatted(modelId,
                used.isEmpty() ? "none" : String.join(", ", used), tokens, outcome);
        try {
            tx.executeWithoutResult(status -> audit.record("assistant.ask", "Assistant", null, details));
        } catch (RuntimeException e) {
            log.warn("Could not write the assistant audit entry", e);
        }
    }
}
