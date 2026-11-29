package com.araskos.ecommerce.auth;

import com.araskos.ecommerce.common.TooManyAttemptsException;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Slows down password guessing: after five wrong passwords for one email address,
 * that address is locked for fifteen minutes. A successful sign-in clears the count.
 * Kept in memory, which is enough for a single instance.
 */
@Component
public class LoginThrottle {

    static final int MAX_FAILURES = 5;
    static final Duration LOCK = Duration.ofMinutes(15);

    private record Failures(int count, Instant since) {
    }

    private final Map<String, Failures> failures = new ConcurrentHashMap<>();
    private final Clock clock;

    public LoginThrottle() {
        this(Clock.systemUTC());
    }

    LoginThrottle(Clock clock) {
        this.clock = clock;
    }

    /** Throws when this email has failed too often recently. */
    public void check(String email) {
        Failures f = failures.get(key(email));
        if (f == null || f.count() < MAX_FAILURES) {
            return;
        }
        Duration left = Duration.between(clock.instant(), f.since().plus(LOCK));
        if (left.isNegative() || left.isZero()) {
            failures.remove(key(email));
            return;
        }
        long minutes = Math.max(1, (left.toSeconds() + 59) / 60);
        throw new TooManyAttemptsException("Too many failed sign-ins. Try again in %d minutes.".formatted(minutes));
    }

    public void failed(String email) {
        Instant now = clock.instant();
        failures.merge(key(email), new Failures(1, now), (old, one) ->
                Duration.between(old.since(), now).compareTo(LOCK) > 0 ? one : new Failures(old.count() + 1, old.since()));
    }

    public void succeeded(String email) {
        failures.remove(key(email));
    }

    private static String key(String email) {
        return email == null ? "" : email.trim().toLowerCase();
    }
}
