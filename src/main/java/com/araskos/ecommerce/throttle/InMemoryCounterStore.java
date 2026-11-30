package com.araskos.ecommerce.throttle;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Counters in this JVM only: for unit tests and tools, never shared between instances. */
public class InMemoryCounterStore implements CounterStore {

    private static final int PRUNE_ABOVE = 50_000;

    private final Map<String, Counter> counters = new ConcurrentHashMap<>();

    @Override
    public Taken take(String key, int max, Duration window, Instant now) {
        prune(now.minus(window));
        boolean[] taken = new boolean[1];
        Counter after = counters.compute(key, (k, old) -> {
            if (old == null || !old.windowStart().plus(window).isAfter(now)) {
                taken[0] = true;
                return new Counter(k, 1, now);
            }
            if (old.count() >= max) {
                return old;
            }
            taken[0] = true;
            return new Counter(k, old.count() + 1, old.windowStart());
        });
        return new Taken(taken[0], after);
    }

    @Override
    public void giveBack(String key) {
        counters.computeIfPresent(key, (k, old) -> old.count() <= 1 ? null : new Counter(k, old.count() - 1, old.windowStart()));
    }

    @Override
    public void remove(String key) {
        counters.remove(key);
    }

    @Override
    public Counter get(String key) {
        return counters.get(key);
    }

    @Override
    public int add(String key, int delta, Instant windowStart) {
        prune(windowStart.minus(Duration.ofHours(1)));
        return counters.compute(key, (k, old) -> old == null || old.windowStart().isBefore(windowStart)
                ? new Counter(k, delta, windowStart)
                : new Counter(k, old.count() + delta, old.windowStart())).count();
    }

    @Override
    public List<Counter> findAtLeast(String prefix, int min, Instant since) {
        return counters.values().stream()
                .filter(c -> c.key().startsWith(prefix) && c.count() >= min && c.windowStart().isAfter(since))
                .toList();
    }

    @Override
    public int removeOlderThan(Instant before) {
        int size = counters.size();
        counters.values().removeIf(c -> c.windowStart().isBefore(before));
        return size - counters.size();
    }

    // Someone trying thousands of made-up addresses must not be able to fill the memory
    private void prune(Instant before) {
        if (counters.size() > PRUNE_ABOVE) {
            removeOlderThan(before);
        }
    }
}
