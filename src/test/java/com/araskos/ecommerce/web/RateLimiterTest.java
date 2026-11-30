package com.araskos.ecommerce.web;

import com.araskos.ecommerce.throttle.CounterStore;
import com.araskos.ecommerce.throttle.InMemoryCounterStore;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

class RateLimiterTest {

    private Instant now = Instant.parse("2026-11-29T12:00:00Z");
    private final Clock clock = new Clock() {
        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    };

    @Test
    void allowsUpToTheLimitPerMinuteAndEachClientSeparately() {
        RateLimiter limiter = new RateLimiter(3, clock);
        assertThat(limiter.allow("1.1.1.1")).isTrue();
        assertThat(limiter.allow("1.1.1.1")).isTrue();
        assertThat(limiter.allow("1.1.1.1")).isTrue();
        assertThat(limiter.allow("1.1.1.1")).isFalse();
        assertThat(limiter.allow("2.2.2.2")).isTrue();
        assertThat(limiter.retryAfterSeconds("1.1.1.1")).isBetween(1L, 60L);

        now = now.plus(Duration.ofSeconds(61));
        assertThat(limiter.allow("1.1.1.1")).isTrue();
    }

    @Test
    void theCountIsSharedSoARestartedOrSecondInstanceKeepsCounting() {
        CounterStore store = new InMemoryCounterStore();
        RateLimiter first = new RateLimiter(5, clock, store, 1);
        for (int i = 0; i < 3; i++) {
            assertThat(first.allow("1.1.1.1")).isTrue();
        }
        RateLimiter second = new RateLimiter(5, clock, store, 1);
        assertThat(second.allow("1.1.1.1")).isTrue();
        assertThat(first.allow("1.1.1.1")).isTrue();
        assertThat(second.allow("1.1.1.1")).isFalse();
        assertThat(first.allow("1.1.1.1")).isFalse();
    }

    @Test
    void requestsAreSentToTheSharedCountInBatches() {
        CountingStore store = new CountingStore();
        RateLimiter limiter = new RateLimiter(300, clock, store, RateLimiter.defaultBatch(300));
        for (int i = 0; i < 150; i++) {
            assertThat(limiter.allow("1.1.1.1")).isTrue();
        }
        // The first request of the window, then one write per fifteen requests
        assertThat(store.writes).isEqualTo(1 + 149 / 15);
        assertThat(store.get("rate:1.1.1.1").count()).isEqualTo(1 + (149 / 15) * 15);

        // A quiet client is still sent after a few seconds
        now = now.plus(RateLimiter.SYNC_EVERY);
        limiter.allow("1.1.1.1");
        assertThat(store.writes).isEqualTo(2 + 149 / 15);
    }

    @Test
    void whenTheSharedCountCannotBeReachedTheLocalCountDecides() {
        CounterStore broken = new InMemoryCounterStore() {
            @Override
            public int add(String key, int delta, Instant windowStart) {
                throw new org.springframework.dao.DataAccessResourceFailureException("database down");
            }
        };
        RateLimiter limiter = new RateLimiter(3, clock, broken, 1);
        assertThat(limiter.allow("1.1.1.1")).isTrue();
        assertThat(limiter.allow("1.1.1.1")).isTrue();
        assertThat(limiter.allow("1.1.1.1")).isTrue();
        assertThat(limiter.allow("1.1.1.1")).isFalse();
    }

    @Test
    void requestsCountedWhileTheSharedCountWasDownAreSentOnceItIsBack() {
        int[] failures = {2};
        CounterStore flaky = new InMemoryCounterStore() {
            @Override
            public int add(String key, int delta, Instant windowStart) {
                if (failures[0]-- > 0) {
                    throw new org.springframework.dao.DataAccessResourceFailureException("database down");
                }
                return super.add(key, delta, windowStart);
            }
        };
        RateLimiter limiter = new RateLimiter(3, clock, flaky, 1);
        int allowed = 0;
        for (int i = 0; i < 6; i++) {
            allowed += limiter.allow("1.1.1.1") ? 1 : 0;
            // A failed write is tried again after a pause
            now = now.plus(RateLimiter.SYNC_EVERY);
        }
        assertThat(allowed).isEqualTo(3);
        assertThat(flaky.get("rate:1.1.1.1").count()).isGreaterThanOrEqualTo(3);
    }

    @Test
    void noConnectionForTheSharedCountFallsBackToTheLocalCount() {
        CounterStore unreachable = new InMemoryCounterStore() {
            @Override
            public int add(String key, int delta, Instant windowStart) {
                throw new org.springframework.transaction.CannotCreateTransactionException("Could not open a connection");
            }
        };
        RateLimiter limiter = new RateLimiter(2, clock, unreachable, 1);
        assertThat(limiter.allow("1.1.1.1")).isTrue();
        assertThat(limiter.allow("1.1.1.1")).isTrue();
        assertThat(limiter.allow("1.1.1.1")).isFalse();
    }

    private static final class CountingStore extends InMemoryCounterStore {
        int writes;

        @Override
        public int add(String key, int delta, Instant windowStart) {
            writes++;
            return super.add(key, delta, windowStart);
        }
    }
}
