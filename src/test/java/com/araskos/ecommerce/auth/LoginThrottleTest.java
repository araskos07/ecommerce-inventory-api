package com.araskos.ecommerce.auth;

import com.araskos.ecommerce.common.TooManyAttemptsException;
import com.araskos.ecommerce.throttle.CounterStore;
import com.araskos.ecommerce.throttle.InMemoryCounterStore;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LoginThrottleTest {

    private Instant now = Instant.parse("2026-11-29T12:00:00Z");
    private final Clock clock = new Clock() {
        @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(java.time.ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    };
    private final CounterStore store = new InMemoryCounterStore();
    private final LoginThrottle throttle = new LoginThrottle(store, clock);

    @Test
    void locksAnAddressAfterFiveWrongPasswordsAndUnlocksAfterFifteenMinutes() {
        for (int i = 0; i < LoginThrottle.MAX_FAILURES - 1; i++) {
            throttle.failed("Ana@Shop.local", "192.0.2.1");
        }
        assertThatCode(() -> throttle.check("ana@shop.local", "192.0.2.1")).doesNotThrowAnyException();

        throttle.failed("ana@shop.local", "192.0.2.1");
        assertThatThrownBy(() -> throttle.check(" ANA@shop.local ", "192.0.2.1"))
                .isInstanceOf(TooManyAttemptsException.class)
                .hasMessage("Too many failed sign-ins. Try again in 15 minutes.");

        now = now.plus(LoginThrottle.LOCK).plus(Duration.ofSeconds(1));
        assertThatCode(() -> throttle.check("ana@shop.local", "192.0.2.1")).doesNotThrowAnyException();
    }

    @Test
    void aSuccessfulSignInClearsEarlierMistakes() {
        for (int i = 0; i < LoginThrottle.MAX_FAILURES - 1; i++) {
            throttle.failed("ola@shop.local", "192.0.2.1");
        }
        throttle.succeeded("ola@shop.local", "192.0.2.1");
        throttle.failed("ola@shop.local", "192.0.2.1");
        assertThatCode(() -> throttle.check("ola@shop.local", "192.0.2.1")).doesNotThrowAnyException();
    }

    @Test
    void aLockHoldsForEveryThrottleThatSharesTheCounters() {
        for (int i = 0; i < LoginThrottle.MAX_FAILURES; i++) {
            throttle.reserve("ana@shop.local", "192.0.2.1");
        }
        // A restarted application, or a second instance, reads the same counters
        LoginThrottle other = new LoginThrottle(store, clock);
        assertThatThrownBy(() -> other.reserve("ana@shop.local", "192.0.2.1")).isInstanceOf(TooManyAttemptsException.class);
        assertThat(other.locked()).extracting(LoginThrottle.Lock::key).containsExactly("ana@shop.local (192.0.2.1)");
    }

    @Test
    void anAddressLockedAcrossAccountsIsListedByItsAddress() {
        for (int i = 0; i < LoginThrottle.MAX_FAILURES_PER_IP; i++) {
            throttle.reserve("user" + i + "@shop.local", "192.0.2.9");
        }
        assertThatThrownBy(() -> throttle.reserve("someone@shop.local", "192.0.2.9"))
                .isInstanceOf(LoginThrottle.Locked.class)
                .hasMessage("Too many failed sign-ins. Try again in 15 minutes.");
        assertThat(throttle.locked()).extracting(LoginThrottle.Lock::key, LoginThrottle.Lock::until)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("ip:192.0.2.9", now.plus(LoginThrottle.LOCK)));
        // The refused attempt took nothing from the pair, so the account is not locked for that address
        assertThatCode(() -> throttle.check("someone@shop.local", "192.0.2.9")).doesNotThrowAnyException();
    }

    @Test
    void attemptsRefusedDuringOneLockNameTheSameWindowAndANewLockANewOne() {
        for (int i = 0; i < LoginThrottle.MAX_FAILURES; i++) {
            throttle.reserve("ola@shop.local", "192.0.2.1");
        }
        String first = window(() -> throttle.reserve("ola@shop.local", "192.0.2.1"));
        now = now.plusSeconds(60);
        assertThat(window(() -> throttle.reserve("ola@shop.local", "192.0.2.1"))).isEqualTo(first);

        now = now.plus(LoginThrottle.LOCK);
        for (int i = 0; i < LoginThrottle.MAX_FAILURES; i++) {
            throttle.reserve("ola@shop.local", "192.0.2.1");
        }
        assertThat(window(() -> throttle.reserve("ola@shop.local", "192.0.2.1"))).isNotEqualTo(first);
    }

    private static String window(Runnable attempt) {
        try {
            attempt.run();
        } catch (LoginThrottle.Locked locked) {
            return locked.window();
        }
        throw new AssertionError("Expected the attempt to be refused");
    }
}
