package com.araskos.ecommerce.assistant;

import com.araskos.ecommerce.assistant.provider.CallGuard;
import com.araskos.ecommerce.assistant.tool.Caller;
import com.araskos.ecommerce.user.Permission;
import jakarta.annotation.PreDestroy;
import org.slf4j.MDC;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The assistant API. {@code GET /status} tells the interface whether to show the assistant at all and which
 * models to offer; it never reveals keys, provider addresses or why a provider is missing.
 * {@code POST /ask} streams the answer as server-sent events (start, delta, tool, notice, done or error) on
 * a worker thread that carries the caller's security context. The caller's id and authorities are captured
 * here, on the request thread, and every tool permission is checked against that captured identity.
 */
@io.swagger.v3.oas.annotations.tags.Tag(name = "Guidance")
@RestController
@RequestMapping("/api/assistant")
public class AssistantController {

    static final long HEARTBEAT_SECONDS = 15;

    private final AssistantService service;
    private final AssistantProperties properties;
    private final JsonMapper json;
    private final ThreadPoolExecutor workers;
    private final ScheduledExecutorService timers;

    public AssistantController(AssistantService service, AssistantProperties properties, JsonMapper json) {
        this.service = service;
        this.properties = properties;
        this.json = json;
        int threads = Math.max(1, properties.concurrency());
        AtomicInteger n = new AtomicInteger();
        this.workers = new ThreadPoolExecutor(threads, threads, 60, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(threads * 2), r -> {
                    Thread t = new Thread(r, "assistant-" + n.incrementAndGet());
                    t.setDaemon(true);
                    return t;
                });
        this.workers.allowCoreThreadTimeOut(true);
        this.timers = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "assistant-timer");
            t.setDaemon(true);
            return t;
        });
    }

    @PreDestroy
    void stop() {
        workers.shutdownNow();
        timers.shutdownNow();
    }

    /** The signed-in person, captured from this request; permissions are checked against it, not the thread. */
    private static Caller caller() {
        return Caller.from(SecurityContextHolder.getContext().getAuthentication())
                .orElseThrow(() -> new AssistantException(org.springframework.http.HttpStatus.UNAUTHORIZED, "signed_out",
                        "Please sign in to continue"));
    }

    @io.swagger.v3.oas.annotations.Operation(summary = "Get guidance availability")
    @GetMapping("/status")
    public Map<String, Object> status() {
        Map<String, Object> out = new LinkedHashMap<>();
        Caller caller = caller();
        ModelCatalog catalog = service.catalog();
        ModelCatalog.State state = catalog.state();
        boolean available = state == ModelCatalog.State.AVAILABLE && caller.can(Permission.ASSISTANT_USE);
        out.put("available", available);
        if (!available) {
            out.put("reason", state == ModelCatalog.State.AVAILABLE ? "not_allowed"
                    : state == ModelCatalog.State.DISABLED ? "disabled" : "not_configured");
            return out;
        }
        out.put("models", catalog.options());
        out.put("defaultModel", catalog.defaultModel());
        out.put("remainingToday", service.remainingToday(caller.userId()));
        out.put("maxQuestionChars", properties.maxQuestionChars());
        return out;
    }

    public record AskRequest(String question, String model, List<AssistantService.Turn> history) {
    }

    @io.swagger.v3.oas.annotations.Operation(summary = "Stream an answer to a question")
    @PostMapping("/ask")
    @PreAuthorize("hasAuthority('ASSISTANT_USE')")
    public ResponseEntity<SseEmitter> ask(@RequestBody AskRequest request) {
        Caller caller = caller();
        if (!caller.can(Permission.ASSISTANT_USE)) {
            throw new AssistantException(org.springframework.http.HttpStatus.FORBIDDEN, "not_allowed",
                    "Your account does not have access to this action");
        }
        AssistantService.Ticket ticket = service.admit(caller,
                new AssistantService.Question(request.question(), request.model(), request.history()));
        long timeoutMs = TimeUnit.SECONDS.toMillis(Math.max(10, properties.timeoutSeconds()));
        SseEmitter emitter = new SseEmitter(timeoutMs + 15_000);
        CallGuard guard = new CallGuard();
        AtomicBoolean open = new AtomicBoolean(true);
        Object lock = new Object();
        AssistantService.AnswerSink sink = (name, data) -> {
            if (!open.get()) {
                return;
            }
            synchronized (lock) {
                try {
                    emitter.send(SseEmitter.event().name(name).data(json.writeValueAsString(data), MediaType.TEXT_PLAIN));
                } catch (IOException | IllegalStateException e) {
                    // The person closed the panel or lost the connection: stop the model call
                    open.set(false);
                    guard.cancel();
                }
            }
        };
        emitter.onCompletion(guard::cancel);
        emitter.onTimeout(guard::cancel);
        emitter.onError(e -> guard.cancel());

        SecurityContext context = SecurityContextHolder.getContext();
        Map<String, String> mdc = MDC.getCopyOfContextMap();
        long started = System.nanoTime();
        AtomicBoolean timedOut = new AtomicBoolean();
        ScheduledFuture<?> heartbeat = timers.scheduleAtFixedRate(() -> {
            if (System.nanoTime() - started > TimeUnit.MILLISECONDS.toNanos(timeoutMs)) {
                timedOut.set(true);
                guard.cancel();
                return;
            }
            synchronized (lock) {
                try {
                    if (open.get()) {
                        emitter.send(SseEmitter.event().comment("keep-alive"));
                    }
                } catch (IOException | IllegalStateException e) {
                    open.set(false);
                    guard.cancel();
                }
            }
        }, HEARTBEAT_SECONDS, HEARTBEAT_SECONDS, TimeUnit.SECONDS);

        Runnable work = () -> {
            SecurityContextHolder.setContext(context);
            if (mdc != null) {
                MDC.setContextMap(mdc);
            }
            try {
                service.answer(ticket, (name, data) -> {
                    if ("error".equals(name) && timedOut.get()) {
                        sink.event("error", Map.of("code", "timeout", "message", "The answer took too long and was stopped."));
                    } else {
                        sink.event(name, data);
                    }
                }, guard);
            } finally {
                heartbeat.cancel(false);
                open.set(false);
                synchronized (lock) {
                    emitter.complete();
                }
                SecurityContextHolder.clearContext();
                MDC.clear();
            }
        };
        try {
            workers.execute(work);
        } catch (RejectedExecutionException e) {
            heartbeat.cancel(false);
            service.release(ticket);
            throw new AssistantException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE, "busy",
                    "The assistant is busy. Try again in a moment.");
        }
        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-cache, no-store")
                .header("X-Accel-Buffering", "no")
                .contentType(MediaType.TEXT_EVENT_STREAM)
                .body(emitter);
    }

    @ExceptionHandler(AssistantException.class)
    public ResponseEntity<ProblemDetail> handle(AssistantException e) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(e.status(), e.getMessage());
        problem.setProperty("code", e.code());
        ResponseEntity.BodyBuilder response = ResponseEntity.status(e.status()).contentType(MediaType.APPLICATION_PROBLEM_JSON);
        if (e.status().value() == 429) {
            response.header(HttpHeaders.RETRY_AFTER, "60");
        }
        return response.body(problem);
    }
}
