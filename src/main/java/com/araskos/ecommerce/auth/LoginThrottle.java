package com.araskos.ecommerce.auth;

import com.araskos.ecommerce.common.TooManyAttemptsException;
import com.araskos.ecommerce.throttle.CounterStore;
import com.araskos.ecommerce.throttle.InMemoryCounterStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/**
 * Slows down password guessing: five failures for an email and client IP pair, or twenty from
 * one IP across accounts, lock that key for fifteen minutes. A successful sign-in clears only
 * the pair's count. The counts are kept in the database, so a lock holds across restarts and
 * on every instance of the application.
 */
@Component
public class LoginThrottle {

    static final int MAX_FAILURES = 5;
    static final int MAX_FAILURES_PER_IP = 20;
    static final Duration LOCK = Duration.ofMinutes(15);

    private static final String PAIR = "login:";
    private static final String ADDRESS = "login-ip:";
    // Keeps the key inside its column, whatever length the typed email has
    private static final int MAX_EMAIL_IN_KEY = 200;

    private final CounterStore store;
    private final Clock clock;

    /** Counts in memory only, for tests. */
    public LoginThrottle() {
        this(new InMemoryCounterStore(), Clock.systemUTC());
    }

    LoginThrottle(Clock clock) {
        this(new InMemoryCounterStore(), clock);
    }

    @Autowired
    public LoginThrottle(CounterStore store) {
        this(store, Clock.systemUTC());
    }

    public LoginThrottle(CounterStore store, Clock clock) {
        this.store = store;
        this.clock = clock;
    }

    public record Lock(String key, Instant until) {
    }

    /**
     * The sign-in was refused because a key is locked. {@link #window()} names the key and the moment its lock
     * started, so the refused attempts of one lock can be recorded together.
     */
    public static class Locked extends TooManyAttemptsException {
        private final String window;

        Locked(String message, String window) {
            super(message);
            this.window = window;
        }

        public String window() {
            return window;
        }
    }

    /** Throws when this email and client IP pair has failed too often recently. */
    public void check(String email, String ip) {
        String key = pairKey(email, ip);
        CounterStore.Counter counter = store.get(key);
        if (counter != null && counter.count() >= MAX_FAILURES) {
            Instant now = clock.instant();
            if (counter.windowStart().plus(LOCK).isAfter(now)) {
                throw locked(key, counter, now);
            }
        }
    }

    /**
     * Counts this sign-in as a failure before the password is checked, for the email and client IP pair and
     * for the IP, or throws when either is locked. Taking the attempt atomically means parallel guesses cannot
     * all pass the check before any of them is counted. {@link #succeeded} gives the attempt back.
     */
    public void reserve(String email, String ip) {
        Instant now = clock.instant();
        String pair = pairKey(email, ip);
        CounterStore.Taken forPair = store.take(pair, MAX_FAILURES, LOCK, now);
        if (!forPair.taken()) {
            throw locked(pair, forPair.counter(), now);
        }
        String address = addressKey(ip);
        CounterStore.Taken forAddress = store.take(address, MAX_FAILURES_PER_IP, LOCK, now);
        if (!forAddress.taken()) {
            store.giveBack(pair);
            throw locked(address, forAddress.counter(), now);
        }
    }

    /** Addresses and emails that are locked right now, for the owner's security page. */
    public List<Lock> locked() {
        Instant since = clock.instant().minus(LOCK);
        return Stream.concat(
                        store.findAtLeast(PAIR, MAX_FAILURES, since).stream(),
                        store.findAtLeast(ADDRESS, MAX_FAILURES_PER_IP, since).stream())
                .map(c -> new Lock(display(c.key()), c.windowStart().plus(LOCK)))
                .toList();
    }

    public void failed(String email, String ip) {
        store.take(pairKey(email, ip), Integer.MAX_VALUE, LOCK, clock.instant());
    }

    /** A correct password: clears the pair's failures and gives back the attempt taken from the IP. */
    public void succeeded(String email, String ip) {
        store.remove(pairKey(email, ip));
        store.giveBack(addressKey(ip));
    }

    private static Locked locked(String key, CounterStore.Counter counter, Instant now) {
        long seconds = Duration.between(now, counter.windowStart().plus(LOCK)).toSeconds();
        return new Locked("Too many failed sign-ins. Try again in %d minutes.".formatted(Math.max(1, (seconds + 59) / 60)),
                key + "@" + counter.windowStart().getEpochSecond());
    }

    private static String pairKey(String email, String ip) {
        String normalized = normalize(email);
        if (normalized.length() > MAX_EMAIL_IN_KEY) {
            normalized = normalized.substring(0, MAX_EMAIL_IN_KEY);
        }
        return PAIR + normalized + "|" + normalize(ip);
    }

    private static String addressKey(String ip) {
        return ADDRESS + normalize(ip);
    }

    // "ip:203.0.113.9" for an address, "ana@shop.local (203.0.113.9)" for an email and address pair
    private static String display(String key) {
        if (key.startsWith(ADDRESS)) {
            return "ip:" + key.substring(ADDRESS.length());
        }
        String pair = key.substring(PAIR.length());
        int split = pair.lastIndexOf('|');
        return pair.substring(0, split) + " (" + pair.substring(split + 1) + ")";
    }

    private static String normalize(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }
}
