package com.araskos.ecommerce.auth.twofactor;

import com.araskos.ecommerce.common.TooManyAttemptsException;
import com.araskos.ecommerce.throttle.CounterStore;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * Slows down guessing of authenticator and recovery codes the way passwords are protected: every attempt is
 * counted before the code is checked, and five wrong codes for one account lock code entry for that account
 * for fifteen minutes. The count is per account and not per address, because whoever reaches this step already
 * knows the password. Counts live in the shared counter table, so the lock holds on every instance.
 */
@Component
public class TwoFactorThrottle {

    static final int MAX_FAILURES = 5;
    static final Duration LOCK = Duration.ofMinutes(15);
    private static final String PREFIX = "2fa:";

    private final CounterStore store;
    private final Clock clock;

    @org.springframework.beans.factory.annotation.Autowired
    public TwoFactorThrottle(CounterStore store) {
        this(store, Clock.systemUTC());
    }

    TwoFactorThrottle(CounterStore store, Clock clock) {
        this.store = store;
        this.clock = clock;
    }

    /** Counts an attempt, or throws when this account's code entry is locked. */
    public void reserve(long userId) {
        Instant now = clock.instant();
        CounterStore.Taken taken = store.take(PREFIX + userId, MAX_FAILURES, LOCK, now);
        if (!taken.taken()) {
            long seconds = Duration.between(now, taken.counter().windowStart().plus(LOCK)).toSeconds();
            throw new TooManyAttemptsException("Too many wrong codes. Try again in %d minutes."
                    .formatted(Math.max(1, (seconds + 59) / 60)));
        }
    }

    /** A correct code clears the account's count. */
    public void succeeded(long userId) {
        store.remove(PREFIX + userId);
    }
}
