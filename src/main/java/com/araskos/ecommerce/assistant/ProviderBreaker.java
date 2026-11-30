package com.araskos.ecommerce.assistant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A circuit breaker per model provider, kept by each instance on its own: after {@value #FAILURES} failed calls
 * in a row (network errors, time-outs, error statuses, unreadable answers) the provider counts as unavailable
 * for {@link #OPEN_FOR}, and the assistant says so at once instead of calling it. The first call after that
 * tries again; one success closes the breaker. Per instance, so instances may notice an outage at slightly
 * different times; that only means a few more failed calls, never an answer that skipped a check.
 */
@Component
public class ProviderBreaker {

    private static final Logger log = LoggerFactory.getLogger(ProviderBreaker.class);
    static final int FAILURES = 3;
    static final Duration OPEN_FOR = Duration.ofSeconds(60);

    private record State(int failures, Instant openUntil) {
    }

    private final Map<String, State> states = new ConcurrentHashMap<>();
    private volatile Clock clock = Clock.systemUTC();

    /** True while the provider counts as unavailable. */
    public boolean isOpen(String providerId) {
        State state = states.get(providerId);
        return state != null && state.openUntil() != null && clock.instant().isBefore(state.openUntil());
    }

    public void success(String providerId) {
        states.remove(providerId);
    }

    /** Counts a failed call; returns true when this failure opened the breaker. */
    public boolean failure(String providerId) {
        boolean[] opened = {false};
        states.compute(providerId, (id, old) -> {
            int failures = (old == null ? 0 : old.failures()) + 1;
            if (failures >= FAILURES) {
                opened[0] = true;
                log.warn("Assistant provider {} failed {} times in a row: treated as unavailable for {} seconds",
                        id, failures, OPEN_FOR.toSeconds());
                return new State(0, clock.instant().plus(OPEN_FOR));
            }
            return new State(failures, old == null ? null : old.openUntil());
        });
        return opened[0];
    }

    // For tests
    void reset() {
        states.clear();
    }

    void useClock(Clock clock) {
        this.clock = clock;
    }
}
