package com.araskos.ecommerce.assistant.guard;

import com.araskos.ecommerce.audit.AuditService;
import com.araskos.ecommerce.throttle.CounterStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * Pauses the assistant for a person who keeps asking it things it refuses or answers it withholds: after
 * {@code limit} such questions within {@code window} it is paused for {@code pause}. The counts live in the
 * shared counter table, so they hold on every instance; each pause leaves one audit entry (no question text).
 */
public class AbuseThrottle {

    private static final Logger log = LoggerFactory.getLogger(AbuseThrottle.class);
    static final String STRIKES = "assistant-strike:";
    static final String PAUSED = "assistant-pause:";

    private final CounterStore store;
    private final AuditService audit;
    private final TransactionTemplate tx;
    private final int limit;
    private final Duration window;
    private final Duration pause;
    private final Clock clock;

    public AbuseThrottle(CounterStore store, AuditService audit, PlatformTransactionManager transactionManager,
                         int limit, Duration window, Duration pause, Clock clock) {
        this.store = store;
        this.audit = audit;
        this.tx = new TransactionTemplate(transactionManager);
        this.limit = Math.max(1, limit);
        this.window = window;
        this.pause = pause;
        this.clock = clock;
    }

    /** Seconds until the person may ask again, or 0 when the assistant is not paused for them. */
    public long pausedForSeconds(long userId) {
        CounterStore.Counter paused = store.get(PAUSED + userId);
        if (paused == null || paused.count() < 1) {
            return 0;
        }
        long left = Duration.between(clock.instant(), paused.windowStart().plus(pause)).toSeconds();
        return Math.max(0, left);
    }

    /** Counts one refused or withheld question; returns true when it starts a pause. */
    public boolean strike(long userId) {
        Instant now = clock.instant();
        CounterStore.Taken taken = store.take(STRIKES + userId, limit, window, now);
        if (taken.counter().count() < limit) {
            return false;
        }
        store.remove(STRIKES + userId);
        store.remove(PAUSED + userId);
        store.take(PAUSED + userId, 1, pause, now);
        try {
            tx.executeWithoutResult(status -> audit.record("assistant.pause", "Assistant", null,
                    "Paused for %d minutes after %d refused or withheld questions".formatted(pause.toMinutes(), limit)));
        } catch (RuntimeException e) {
            log.warn("Could not write the assistant pause audit entry", e);
        }
        return true;
    }
}
