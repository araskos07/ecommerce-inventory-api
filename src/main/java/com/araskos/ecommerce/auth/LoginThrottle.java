package com.araskos.ecommerce.auth;

import com.araskos.ecommerce.common.TooManyAttemptsException;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Slows down password guessing: five failures for an email and client IP pair, or twenty from
 * one IP across accounts, lock that key for fifteen minutes. A successful sign-in clears only
 * the pair's count. Kept in memory, which is enough for a single instance.
 */
@Component
public class LoginThrottle {

    static final int MAX_FAILURES = 5;
    static final int MAX_FAILURES_PER_IP = 20;
    static final Duration LOCK = Duration.ofMinutes(15);

    private record Failures(int count, Instant since) {
    }

    private record Key(String email, String ip) {
        String display() {
            return email == null ? "ip:" + ip : email + " (" + ip + ")";
        }
    }

    private final Map<Key, Failures> failures = new ConcurrentHashMap<>();
    private final Clock clock;

    public LoginThrottle() {
        this(Clock.systemUTC());
    }

    LoginThrottle(Clock clock) {
        this.clock = clock;
    }

    public record Lock(String key, Instant until) {
    }

    /** Throws when this email and client IP pair has failed too often recently. */
    public void check(String email, String ip) {
        check(accountKey(email, ip), MAX_FAILURES);
    }

    /** Throws when this IP address has failed too often recently, across any accounts. */
    public void checkIp(String ip) {
        check(new Key(null, key(ip)), MAX_FAILURES_PER_IP);
    }

    public void failedFromIp(String ip) {
        recordFailure(new Key(null, key(ip)));
    }

    /** Addresses and emails that are locked right now, for the owner's security page. */
    public java.util.List<Lock> locked() {
        Instant now = clock.instant();
        return failures.entrySet().stream()
                .filter(e -> e.getValue().count() >= (e.getKey().email() == null ? MAX_FAILURES_PER_IP : MAX_FAILURES))
                .map(e -> new Lock(e.getKey().display(), e.getValue().since().plus(LOCK)))
                .filter(l -> l.until().isAfter(now))
                .toList();
    }

    private void check(Key key, int max) {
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

    public void failed(String email, String ip) {
        recordFailure(accountKey(email, ip));
    }

    private void recordFailure(Key key) {
        Instant now = clock.instant();
        // Someone trying thousands of made-up addresses must not be able to fill the memory
        if (failures.size() > 10_000) {
            failures.values().removeIf(f -> Duration.between(f.since(), now).compareTo(LOCK) > 0);
        }
        failures.merge(key, new Failures(1, now), (old, one) ->
                Duration.between(old.since(), now).compareTo(LOCK) > 0 ? one : new Failures(old.count() + 1, old.since()));
    }

    public void succeeded(String email, String ip) {
        failures.remove(accountKey(email, ip));
    }

    private static Key accountKey(String email, String ip) {
        return new Key(key(email), key(ip));
    }

    private static String key(String email) {
        return email == null ? "" : email.trim().toLowerCase(java.util.Locale.ROOT);
    }
}
