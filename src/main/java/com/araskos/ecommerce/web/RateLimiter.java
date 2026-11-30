package com.araskos.ecommerce.web;

import com.araskos.ecommerce.common.LogSanitizer;
import com.araskos.ecommerce.throttle.CounterStore;
import com.araskos.ecommerce.throttle.InMemoryCounterStore;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.TransactionException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A fixed one-minute window per client: at most N requests, then "try again in a moment". The windows start
 * on the minute, so every instance counts in the same window.
 * <p>
 * The count is shared through the {@link CounterStore} without a database write per request: each instance
 * counts locally and adds its count to the shared one in batches (the first request of a client in a window,
 * then every {@code batch} requests or every few seconds). A client can therefore get up to one batch per
 * instance beyond the limit, and a restart forgets at most the last unsent batch. When the shared store cannot
 * be reached, the local count alone decides, so the API stays up.
 */
@Slf4j
public class RateLimiter {

    static final Duration SYNC_EVERY = Duration.ofSeconds(5);
    private static final String KEY = "rate:";

    private static final class Window {
        long minute = Long.MIN_VALUE;
        int unsent;
        // Sent but not yet confirmed by the store; still counts, so slow writes do not hide requests
        int inFlight;
        int shared;
        Instant lastSync;
        Instant retryAt;
    }

    private record Step(long minute, int send, int total) {
    }

    private final Map<String, Window> windows = new ConcurrentHashMap<>();
    private final int perMinute;
    private final int batch;
    private final Clock clock;
    private final CounterStore store;
    private volatile Instant lastStoreWarning = Instant.MIN;

    /** Counts in this JVM only. */
    public RateLimiter(int perMinute, Clock clock) {
        this(perMinute, clock, new InMemoryCounterStore(), defaultBatch(perMinute));
    }

    public RateLimiter(int perMinute, Clock clock, CounterStore store, int batch) {
        this.perMinute = perMinute;
        this.clock = clock;
        this.store = store;
        this.batch = Math.max(1, batch);
    }

    /** One write per this many requests of a client: a twentieth of the limit. */
    static int defaultBatch(int perMinute) {
        return Math.max(1, perMinute / 20);
    }

    /** Counts the request and says whether it may go ahead. */
    public boolean allow(String client) {
        Instant now = clock.instant();
        long minute = now.getEpochSecond() / 60;
        if (windows.size() > 50_000) {
            windows.values().removeIf(w -> w.minute < minute);
        }
        Step step = count(client, minute, now);
        if (step.send() == 0) {
            return step.total() <= perMinute;
        }
        int shared;
        try {
            shared = store.add(KEY + client, step.send(), Instant.ofEpochSecond(minute * 60));
        } catch (DataAccessException | TransactionException e) {
            warn(now, e);
            shared = -1;
        }
        return settle(client, minute, step.send(), shared, now) <= perMinute;
    }

    /** Seconds until the client's window starts again. */
    public long retryAfterSeconds() {
        return Math.max(1, 60 - clock.instant().getEpochSecond() % 60);
    }

    // Counts locally and decides whether this request sends the unsent count to the shared store
    private Step count(String client, long minute, Instant now) {
        Step[] step = new Step[1];
        windows.compute(client, (k, w) -> {
            if (w == null) {
                w = new Window();
            }
            if (w.minute != minute) {
                w.minute = minute;
                w.unsent = 0;
                w.inFlight = 0;
                w.shared = 0;
                w.lastSync = null;
                w.retryAt = null;
            }
            w.unsent++;
            boolean sync = (w.retryAt == null || !w.retryAt.isAfter(now))
                    && (w.lastSync == null || w.unsent >= batch || !w.lastSync.plus(SYNC_EVERY).isAfter(now));
            int send = 0;
            if (sync) {
                send = w.unsent;
                w.unsent = 0;
                w.inFlight += send;
                w.lastSync = now;
            }
            step[0] = new Step(minute, send, w.shared + w.inFlight + w.unsent);
            return w;
        });
        return step[0];
    }

    // Takes in the shared count after sending; when sending failed, keeps the count to send it again
    private int settle(String client, long minute, int sent, int shared, Instant now) {
        int[] total = new int[1];
        windows.compute(client, (k, w) -> {
            if (w == null || w.minute != minute) {
                total[0] = shared < 0 ? sent : shared;
                return w;
            }
            w.inFlight -= sent;
            if (shared < 0) {
                // Not written: kept as unsent, so it goes into the shared count once the store is back, which
                // is tried again after a pause instead of on every request
                w.unsent += sent;
                w.retryAt = now.plus(SYNC_EVERY);
            } else {
                w.shared = Math.max(w.shared, shared);
                w.retryAt = null;
            }
            total[0] = w.shared + w.inFlight + w.unsent;
            return w;
        });
        return total[0];
    }

    private void warn(Instant now, RuntimeException e) {
        if (lastStoreWarning.plus(Duration.ofMinutes(1)).isBefore(now)) {
            lastStoreWarning = now;
            log.warn("Request limit counters are not reachable, counting on this instance only: {}", LogSanitizer.sanitize(e.getMessage()));
        }
    }
}
