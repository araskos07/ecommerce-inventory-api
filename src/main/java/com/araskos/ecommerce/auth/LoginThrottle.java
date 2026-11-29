package com.araskos.ecommerce.auth;

import com.araskos.ecommerce.common.TooManyAttemptsException;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Slows down password guessing: after five wrong passwords for one email address, or twenty from
 * one IP address, that address is locked for fifteen minutes. A successful sign-in clears the count
 * for the email. Kept in memory, which is enough for a single instance.
 */
@Component
public class LoginThrottle {

    static final int MAX_FAILURES = 5;
    static final int MAX_FAILURES_PER_IP = 20;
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

    public record Lock(String key, Instant until) {
    }

    /** Throws when this email has failed too often recently. */
    public void check(String email) {
        check(email, MAX_FAILURES);
    }

    /** Throws when this IP address has failed too often recently, across any accounts. */
    public void checkIp(String ip) {
        check("ip:" + ip, MAX_FAILURES_PER_IP);
    }

    public void failedFromIp(String ip) {
        failed("ip:" + ip);
    }

    /** Addresses and emails that are locked right now, for the owner's security page. */
    public java.util.List<Lock> locked() {
        Instant now = clock.instant();
        return failures.entrySet().stream()
                .filter(e -> e.getValue().count() >= (e.getKey().startsWith("ip:") ? MAX_FAILURES_PER_IP : MAX_FAILURES))
                .map(e -> new Lock(e.getKey(), e.getValue().since().plus(LOCK)))
                .filter(l -> l.until().isAfter(now))
                .toList();
    }

    private void check(String rawKey, int max) {
        String key = key(rawKey);
        Failures f = failures.get(key);
        if (f == null || f.count() < max) {
            return;
        }
        Duration left = Duration.between(clock.instant(), f.since().plus(LOCK));
        if (left.isNegative() || left.isZero()) {
            failures.remove(key);
            return;
        }
        long minutes = Math.max(1, (left.toSeconds() + 59) / 60);
        throw new TooManyAttemptsException("Too many failed sign-ins. Try again in %d minutes.".formatted(minutes));
    }

    public void failed(String email) {
        Instant now = clock.instant();
        // Someone trying thousands of made-up addresses must not be able to fill the memory
        if (failures.size() > 10_000) {
            failures.values().removeIf(f -> Duration.between(f.since(), now).compareTo(LOCK) > 0);
        }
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
