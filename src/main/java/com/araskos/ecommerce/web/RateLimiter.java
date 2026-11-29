package com.araskos.ecommerce.web;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A fixed one-minute window per client: at most N requests, then "try again in a moment".
 * Kept in memory, which is enough for one instance; several instances would share it in Redis.
 */
public class RateLimiter {

    private record Window(Instant start, int count) {
    }

    private final Map<String, Window> windows = new ConcurrentHashMap<>();
    private final int perMinute;
    private final Clock clock;

    public RateLimiter(int perMinute, Clock clock) {
        this.perMinute = perMinute;
        this.clock = clock;
    }

    /** Counts the request and says whether it may go ahead. */
    public boolean allow(String client) {
        Instant now = clock.instant();
        if (windows.size() > 50_000) {
            windows.values().removeIf(w -> Duration.between(w.start(), now).toSeconds() >= 60);
        }
        Window w = windows.compute(client, (k, old) ->
                old == null || Duration.between(old.start(), now).toSeconds() >= 60
                        ? new Window(now, 1) : new Window(old.start(), old.count() + 1));
        return w.count() <= perMinute;
    }

    /** Seconds until the client's window starts again. */
    public long retryAfterSeconds(String client) {
        Window w = windows.get(client);
        return w == null ? 0 : Math.max(1, 60 - Duration.between(w.start(), clock.instant()).toSeconds());
    }
}
