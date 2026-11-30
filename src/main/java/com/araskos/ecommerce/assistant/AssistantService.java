package com.araskos.ecommerce.assistant;

import com.araskos.ecommerce.assistant.provider.CallGuard;
import com.araskos.ecommerce.assistant.provider.ChatMessage;
import com.araskos.ecommerce.assistant.provider.ChatRequest;
import com.araskos.ecommerce.assistant.provider.ChatResponse;
import com.araskos.ecommerce.assistant.provider.ProviderException;
import com.araskos.ecommerce.assistant.provider.ToolCall;
import com.araskos.ecommerce.assistant.provider.ToolSpec;
import com.araskos.ecommerce.assistant.guard.AbuseThrottle;
import com.araskos.ecommerce.assistant.guard.InputGuard;
import com.araskos.ecommerce.assistant.guard.OutputGuard;
import com.araskos.ecommerce.assistant.tool.Caller;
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
import java.util.Locale;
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

    @org.springframework.beans.factory.annotation.Autowired
    private com.araskos.ecommerce.operability.OperationalMetrics metrics;

    private static final Logger log = LoggerFactory.getLogger(AssistantService.class);
    static final int MAX_HISTORY_TURNS = 24;

    /** Receives the events of one answer, in order. */
    public interface AnswerSink {
        void event(String name, Map<String, ?> data);
    }

    /** One earlier message of the conversation, kept by the browser only; only the person's own are used. */
    public record Turn(String role, String text) {
    }

    public record Question(String question, String model, List<Turn> history) {
    }

    /** A question that passed every check and holds this person's slot until it ends. */
    public record Ticket(Caller caller, String modelId, ModelCatalog.Selected selected, String question,
                         List<String> earlier) {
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
    private final ScopeCheck scope;
    private final ProviderBreaker breaker;
    private final AbuseThrottle throttle;
    private final OutputGuard outputGuard;
    private final Set<String> toolNames;

    public AssistantService(AssistantProperties properties, ModelCatalog catalog, ToolRegistry tools,
                            AssistantUsage usage, AuditService audit, PlatformTransactionManager transactionManager,
                            CounterStore counters, ScopeCheck scope, AbuseThrottle throttle, ProviderBreaker breaker) {
        this.scope = scope;
        this.breaker = breaker;
        this.throttle = throttle;
        this.toolNames = Set.copyOf(tools.names());
        List<String> internal = new ArrayList<>(tools.names());
        internal.add(ToolRegistry.UNTRUSTED);
        this.outputGuard = new OutputGuard(AssistantPrompt.OUT_OF_SCOPE,
                List.of(AssistantPrompt.SYSTEM, AssistantPrompt.SCOPE_CHECK, AssistantPrompt.ANSWER_CHECK), internal);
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

    /** Tokens the person may still use today: within their budget and the global one, counting reservations. */
    public long remainingToday(long userId) {
        long mine = properties.dailyTokensPerUser() - usage.usedToday(userId) - usage.reservedToday(userId);
        long everyone = properties.dailyTokensTotal() - usage.usedTodayByEveryone() - usage.reservedTodayByEveryone();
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
        if (breaker.isOpen(selected.provider().id()) || breaker.isOpen(scope.modelFor(selected).provider().id())) {
            throw new AssistantException(HttpStatus.SERVICE_UNAVAILABLE, "unavailable",
                    "The assistant is temporarily unavailable. Try again in a minute.");
        }
        long paused = throttle.pausedForSeconds(userId);
        if (paused > 0) {
            throw new AssistantException(HttpStatus.TOO_MANY_REQUESTS, "paused",
                    "The assistant is paused for you for " + Math.max(1, (paused + 59) / 60)
                            + " minutes after several questions it could not answer");
        }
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
     * The person's own earlier questions sent by the browser, newest last: only messages marked as theirs are
     * taken (anything sent as an answer, tool result or system message is ignored, so the browser cannot put
     * words in the assistant's mouth), questions the input check would refuse are left out, and the newest
     * ones that fit the count and size limits are kept.
     */
    List<String> history(List<Turn> turns) {
        if (turns == null || turns.isEmpty()) {
            return List.of();
        }
        List<String> kept = new ArrayList<>();
        int chars = 0;
        int max = Math.max(0, properties.guard().maxHistoryQuestions());
        List<Turn> recent = turns.subList(Math.max(0, turns.size() - MAX_HISTORY_TURNS), turns.size());
        for (int i = recent.size() - 1; i >= 0 && kept.size() < max; i--) {
            Turn t = recent.get(i);
            if (t == null || !"user".equals(t.role()) || t.text() == null) {
                continue;
            }
            String text = t.text().strip();
            if (text.isEmpty() || text.length() > properties.maxQuestionChars() || InputGuard.check(text) != null) {
                continue;
            }
            if (chars + text.length() > properties.maxHistoryChars()) {
                break;
            }
            chars += text.length();
            kept.addFirst(text);
        }
        return List.copyOf(kept);
    }

    /** The question as the model sees it: today's date, the earlier questions for context, the question. */
    static String questionMessage(Ticket ticket) {
        StringBuilder text = new StringBuilder("Today is ").append(AssistantUsage.today()).append(".\n\n");
        if (!ticket.earlier().isEmpty()) {
            text.append("Earlier questions from the same person, for context only:\n");
            ticket.earlier().forEach(q -> text.append("- ").append(q.replace('\n', ' ')).append('\n'));
            text.append('\n');
        }
        return text.append("Question: ").append(ticket.question()).toString();
    }

    /**
     * Runs the answer on the current thread. Tools are checked against the caller captured in the ticket and
     * only run while this thread carries that caller's security context. Always ends with a "done" or an
     * "error" event and releases the person's slot.
     */
    public void answer(Ticket ticket, AnswerSink sink, CallGuard guard) {
        if (metrics != null) metrics.assistantCall();
        long userId = ticket.userId();
        String modelId = ticket.modelId();
        Set<String> used = new LinkedHashSet<>();
        long[] tokens = {0, 0};
        String outcome = "answered";
        try {
            usage.countQuestion(userId, modelId);
            sink.event("start", Map.of("model", modelId));
            outcome = respond(ticket, sink, guard, used, tokens);
            Map<String, Object> done = new LinkedHashMap<>();
            done.put("inputTokens", tokens[0]);
            done.put("outputTokens", tokens[1]);
            done.put("remainingToday", remainingToday(userId));
            sink.event("done", done);
        } catch (ProviderException e) {
            usage.countFailure(userId, modelId);
            if (guard.cancelled()) {
                outcome = "stopped";
                sink.event("error", Map.of("code", "stopped", "message", e.getMessage()));
            } else {
                // An outage, not a refusal: a neutral message, no provider details and no strike. Nothing of the
                // answer is shown, since it could not be checked.
                outcome = "unavailable (provider)";
                sink.event("refusal", Map.of("code", "unavailable"));
            }
        } catch (RuntimeException e) {
            outcome = "failed";
            log.error("Assistant answer failed", e);
            usage.countFailure(userId, modelId);
            sink.event("error", Map.of("code", "internal", "message", "Something went wrong on our side. Please try again."));
        } finally {
            answering.remove(userId);
            record(modelId, used, tokens[0] + tokens[1], outcome);
        }
    }

    /**
     * The checks and the answer, in order: the input check on the question with its earlier questions, the
     * question check, the model and tool loop (nothing of the answer is sent while it is written), the
     * deterministic answer check, the answer check by the classifier, and only then the answer itself.
     * Returns the outcome for the audit entry.
     */
    private String respond(Ticket ticket, AnswerSink sink, CallGuard guard, Set<String> used, long[] tokens) {
        long userId = ticket.userId();
        List<String> all = new ArrayList<>(ticket.earlier());
        all.add(ticket.question());
        InputGuard.Reason refused = InputGuard.check(String.join("\n", all));
        if (refused != null) {
            // Answered here: no model call, no tokens
            refuse(sink, userId, "out_of_scope");
            return "refused (" + refused.name().toLowerCase(Locale.ROOT) + ")";
        }
        ModelCatalog.Selected checker = scope.modelFor(ticket.selected());
        String checkerId = checker.provider().id() + ":" + checker.model();
        // A check that fails (outage, time limit, stop) ends the question without an answer; see answer()
        ChatResponse topic = call(ticket, checkerId, checker,
                scope.questionRequest(checker.model(), ticket.earlier(), ticket.question()), guard, tokens);
        if (topic == null) {
            sink.event("notice", Map.of("code", "budget"));
            return "budget";
        }
        if (!ScopeCheck.questionInScope(topic)) {
            refuse(sink, userId, "out_of_scope");
            return "refused (question check)";
        }

        StringBuilder answer = new StringBuilder();
        String outcome = converse(ticket, sink, guard, used, tokens, answer);
        if (outcome.equals("budget") || outcome.equals("stopped")) {
            return outcome;
        }
        if (outcome.equals("refused")) {
            // The provider or model declined: counts like any other refusal
            refuse(sink, userId, "out_of_scope");
            return "refused (provider)";
        }
        String text = answer.toString().strip();
        if (text.isEmpty()) {
            // Nothing to show and nothing failed a check: a neutral message, no strike
            sink.event("refusal", Map.of("code", "no_answer"));
            return outcome + " (no answer)";
        }
        OutputGuard.Result checked = outputGuard.check(text);
        if (checked.verdict() == OutputGuard.Verdict.OUT_OF_SCOPE) {
            refuse(sink, userId, "out_of_scope");
            return "refused (model)";
        }
        if (!checked.ok()) {
            refuse(sink, userId, "blocked");
            return "blocked (" + checked.reason() + ")";
        }
        ChatResponse verdict = call(ticket, checkerId, checker, scope.answerRequest(checker.model(), ticket.question(), text),
                guard, tokens);
        if (verdict == null) {
            sink.event("notice", Map.of("code", "budget"));
            return "budget";
        }
        if (!ScopeCheck.answerInScope(verdict)) {
            refuse(sink, userId, "blocked");
            return "blocked (answer check)";
        }
        sink.event("delta", Map.of("text", text));
        return outcome;
    }

    /** The model and tool loop. The answer text is collected in {@code answer}; only progress is sent meanwhile. */
    private String converse(Ticket ticket, AnswerSink sink, CallGuard guard, Set<String> used, long[] tokens,
                            StringBuilder answer) {
        List<ToolSpec> specs = tools.specsFor(ticket.caller());
        List<ChatMessage> messages = new ArrayList<>();
        messages.add(new ChatMessage.User(questionMessage(ticket)));
        int toolCalls = 0;
        for (int step = 1; step <= properties.maxSteps(); step++) {
            if (guard.cancelled()) {
                return "stopped";
            }
            ChatRequest request = new ChatRequest(ticket.selected().model(), AssistantPrompt.SYSTEM, specs, messages,
                    properties.maxOutputTokens());
            ChatResponse response = call(ticket, ticket.modelId(), ticket.selected(), request, guard, tokens);
            if (response == null) {
                sink.event("notice", Map.of("code", "budget"));
                return "budget";
            }
            answer.append(response.text());
            if (response.stopReason() == ChatResponse.StopReason.REFUSAL) {
                return "refused";
            }
            if (response.stopReason() == ChatResponse.StopReason.MAX_TOKENS) {
                // A cut-off answer may hold incomplete tool calls: they never run
                sink.event("notice", Map.of("code", "cut_off"));
                return "cut_off";
            }
            if (response.toolCalls().isEmpty()) {
                return "answered";
            }
            if (step == properties.maxSteps()) {
                sink.event("notice", Map.of("code", "step_limit"));
                return "step_limit";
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
                // Only names this server defines reach the browser; a made-up name becomes "other"
                String shown = toolNames.contains(call.name()) ? call.name() : "other";
                sink.event("tool", Map.of("name", shown, "allowed", result.allowed(), "ok", result.ran()));
            }
            messages.add(new ChatMessage.ToolResults(results));
        }
        return "answered";
    }

    /**
     * One model call within the budgets: its worst case (the output limit plus an estimate of the prompt) is
     * reserved in the shared budget table first, and swapped for the real use afterwards. Returns null, without
     * calling the model, when the reservation does not fit.
     */
    private ChatResponse call(Ticket ticket, String modelId, ModelCatalog.Selected selected, ChatRequest request,
                              CallGuard guard, long[] tokens) {
        long userId = ticket.userId();
        String providerId = selected.provider().id();
        if (breaker.isOpen(providerId)) {
            throw new ProviderException(0, "The model provider is not available right now", true);
        }
        AssistantUsage.Reservation reserved = usage.reserve(userId, modelId, request.maxTokens() + estimateTokens(request),
                properties.dailyTokensPerUser(), properties.dailyTokensTotal());
        if (reserved == null) {
            return null;
        }
        long[] streamed = {0};
        ChatResponse response;
        try {
            response = selected.provider().chat(request, text -> streamed[0] += bytes(text), guard);
        } catch (RuntimeException e) {
            // The provider bills a call that breaks off or is stopped too, but reports no usage for it:
            // count a generous estimate, so stopping answers cannot be used to get around the budgets
            long in = estimateTokens(request);
            long out = estimateTokens(streamed[0]);
            tokens[0] += in;
            tokens[1] += out;
            usage.settle(reserved, userId, modelId, in, out);
            if (e instanceof ProviderException && !guard.cancelled() && breaker.failure(providerId)) {
                recordOutage(providerId);
            }
            throw e;
        }
        breaker.success(providerId);
        // The provider's own counts when it reports them; otherwise the bounds
        long in = response.inputTokens() > 0 ? response.inputTokens() : estimateTokens(request);
        long out = response.outputTokens() > 0 ? response.outputTokens()
                : estimateTokens(Math.max(streamed[0], bytes(response.text())) + response.toolCalls().stream()
                        .mapToLong(c -> bytes(c.name()) + bytes(c.rawArguments())).sum());
        tokens[0] += in;
        tokens[1] += out;
        usage.settle(reserved, userId, modelId, in, out);
        return response;
    }

    /** Sends the fixed refusal (the browser shows it in the person's language) and counts it towards a pause. */
    private void refuse(AnswerSink sink, long userId, String code) {
        if (metrics != null) metrics.assistantRefusal(code);
        sink.event("refusal", Map.of("code", code));
        if (throttle.strike(userId)) {
            sink.event("notice", Map.of("code", "paused"));
        }
    }

    // Message and tool framing the provider adds around what we send (roles, separators, tool wrappers)
    static final int FRAMING = 256;
    static final int FRAMING_PER_PART = 16;

    /**
     * An upper bound for the tokens of a text from its UTF-8 size: byte-level tokenizers never need more than one
     * token per byte, whatever the script or symbols.
     */
    static long estimateTokens(long utf8Bytes) {
        return Math.max(0, utf8Bytes);
    }

    static long bytes(String text) {
        return text == null ? 0 : text.getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
    }

    /** An upper bound for the input tokens of a request: everything sent, in UTF-8 bytes, plus framing. */
    static long estimateTokens(ChatRequest request) {
        long total = FRAMING + bytes(request.system());
        for (ToolSpec spec : request.tools()) {
            total += FRAMING_PER_PART + bytes(spec.name()) + bytes(spec.description()) + bytes(spec.schema().toString());
        }
        for (ChatMessage message : request.messages()) {
            total += FRAMING_PER_PART + switch (message) {
                case ChatMessage.User user -> bytes(user.text());
                case ChatMessage.Assistant assistant -> assistant.raw() != null
                        ? bytes(assistant.raw().toString())
                        : bytes(assistant.text()) + assistant.toolCalls().stream()
                                .mapToLong(c -> FRAMING_PER_PART + bytes(c.name()) + bytes(c.rawArguments())).sum();
                case ChatMessage.ToolResults results -> results.results().stream()
                        .mapToLong(r -> FRAMING_PER_PART + bytes(r.callId()) + bytes(r.content())).sum();
            };
        }
        return estimateTokens(total);
    }

    /** One audit entry and log line for operators each time a provider is taken out for a while. */
    private void recordOutage(String providerId) {
        try {
            tx.executeWithoutResult(status -> audit.record("assistant.unavailable", "Assistant", null,
                    "Provider %s failed %d times in a row; paused for %d seconds".formatted(providerId,
                            ProviderBreaker.FAILURES, ProviderBreaker.OPEN_FOR.toSeconds())));
        } catch (RuntimeException e) {
            log.warn("Could not write the assistant outage audit entry", e);
        }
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
