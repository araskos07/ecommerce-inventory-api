package com.araskos.ecommerce.throttle;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * Counters for the sign-in lock and the request limit. The database implementation is shared by every
 * instance of the application and survives restarts; the in-memory one is for unit tests.
 */
public interface CounterStore {

    /** A counter and the moment its current window started. */
    record Counter(String key, int count, Instant windowStart) {
    }

    /**
     * Adds one to the key's count, unless it already reached {@code max} within {@code window}. A window that
     * started {@code window} or longer ago starts again at one. Atomic: parallel callers cannot all pass.
     *
     * @return the counter after the call; {@code taken} is false when the count was already at the limit
     */
    Taken take(String key, int max, Duration window, Instant now);

    record Taken(boolean taken, Counter counter) {
    }

    /** Gives one back; the counter is removed when it reaches zero. */
    void giveBack(String key);

    void remove(String key);

    /** The counter, or null when there is none. */
    Counter get(String key);

    /**
     * Adds {@code delta} to a counter for fixed windows that start at {@code windowStart}. A counter from an
     * earlier window starts again. Returns the count in the current window after the addition.
     */
    int add(String key, int delta, Instant windowStart);

    /** Counters whose key starts with {@code prefix}, with at least {@code min} counts in a window started after {@code since}. */
    List<Counter> findAtLeast(String prefix, int min, Instant since);

    /** Removes counters whose window started before {@code before}. */
    int removeOlderThan(Instant before);
}
