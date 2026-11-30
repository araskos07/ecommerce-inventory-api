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
    private final TopicGate gate;
    private final AbuseThrottle throttle;
    private final OutputGuard outputGuard;

    public AssistantService(AssistantProperties properties, ModelCatalog catalog, ToolRegistry tools,
                            AssistantUsage usage, AuditService audit, PlatformTransactionManager transactionManager,
                            CounterStore counters, TopicGate gate, AbuseThrottle throttle) {
        this.gate = gate;
        this.throttle = throttle;
        List<String> internal = new ArrayList<>(tools.names());
        internal.add(ToolRegistry.UNTRUSTED);
        this.outputGuard = new OutputGuard(AssistantPrompt.OUT_OF_SCOPE,
                List.of(AssistantPrompt.SYSTEM, AssistantPrompt.SCOPE_CHECK), internal);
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
        long userId = ticket.userId();
        String modelId = ticket.modelId();
        Set<String> used = new LinkedHashSet<>();
        long[] tokens = {0, 0};
        String outcome = "answered";
        OutputGuard.Filter filter = outputGuard.filter();
        try {
            usage.countQuestion(userId, modelId);
            sink.event("start", Map.of("model", modelId));
            InputGuard.Reason refused = InputGuard.check(ticket.question());
            if (refused != null) {
                // Answered here: no model call, no tokens
                outcome = "refused (" + refused.name().toLowerCase(Locale.ROOT) + ")";
                refuse(sink, userId, "out_of_scope");
            } else if (!onTopic(ticket, guard, tokens)) {
                outcome = "refused (topic check)";
                refuse(sink, userId, "out_of_scope");
            } else {
                outcome = converse(ticket, sink, guard, filter, used, tokens);
            }
            Map<String, Object> done = new LinkedHashMap<>();
            done.put("inputTokens", tokens[0]);
            done.put("outputTokens", tokens[1]);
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
            record(modelId, used, tokens[0] + tokens[1], outcome);
        }
    }

    /** Runs the topic check when it is on; its tokens count like any other. */
    private boolean onTopic(Ticket ticket, CallGuard guard, long[] tokens) {
        var checkModel = gate.modelId();
        if (checkModel.isEmpty()) {
            return true;
        }
        long[] estimate = {0};
        TopicGate.Check check;
        try {
            check = gate.check(checkModel.get(), ticket.question(), ticket.earlier(), guard, estimate);
        } catch (RuntimeException e) {
            tokens[0] += estimate[0];
            usage.countTokens(ticket.userId(), checkModel.get(), estimate[0], 0);
            throw e;
        }
        tokens[0] += check.inputTokens();
        tokens[1] += check.outputTokens();
        usage.countTokens(ticket.userId(), check.modelId(), check.inputTokens(), check.outputTokens());
        return check.onTopic();
    }

    /** The model and tool loop. Every piece of text passes the output check before it is sent on. */
    private String converse(Ticket ticket, AnswerSink sink, CallGuard guard, OutputGuard.Filter filter,
                            Set<String> used, long[] tokens) {
        long userId = ticket.userId();
        String modelId = ticket.modelId();
        List<ToolSpec> specs = tools.specsFor(ticket.caller());
        List<ChatMessage> messages = new ArrayList<>();
        messages.add(new ChatMessage.User(questionMessage(ticket)));
        int toolCalls = 0;
        String outcome = "answered";
        try {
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
                        String safe = filter.push(text);
                        if (!safe.isEmpty()) {
                            sink.event("delta", Map.of("text", safe));
                        }
                        if (filter.verdict() != OutputGuard.Verdict.OK) {
                            throw new Withheld();
                        }
                    }, guard);
                } catch (RuntimeException e) {
                    // The provider bills a call that breaks off or is stopped too, but reports no usage for it:
                    // count a generous estimate, so stopping answers cannot be used to get around the budgets
                    long in = estimateTokens(request);
                    long out = estimateTokens(streamed[0]);
                    tokens[0] += in;
                    tokens[1] += out;
                    usage.countTokens(userId, modelId, in, out);
                    throw e;
                }
                tokens[0] += response.inputTokens();
                tokens[1] += response.outputTokens();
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
            String rest = filter.finish();
            if (filter.verdict() == OutputGuard.Verdict.OK) {
                if (!rest.isEmpty()) {
                    sink.event("delta", Map.of("text", rest));
                }
                return outcome;
            }
        } catch (Withheld withheld) {
            // handled below, like a verdict reached at the end
        }
        if (filter.verdict() == OutputGuard.Verdict.OUT_OF_SCOPE) {
            refuse(sink, userId, "out_of_scope");
            return "refused (model)";
        }
        refuse(sink, userId, "blocked");
        return "blocked (" + filter.reason() + ")";
    }

    /** Sends the fixed refusal (the browser shows it in the person's language) and counts it towards a pause. */
    private void refuse(AnswerSink sink, long userId, String code) {
        sink.event("refusal", Map.of("code", code));
        if (throttle.strike(userId)) {
            sink.event("notice", Map.of("code", "paused"));
        }
    }

    /** Stops a model call as soon as the output check withholds the answer. */
    private static final class Withheld extends RuntimeException {
        Withheld() {
            super("withheld", null, false, false);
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
