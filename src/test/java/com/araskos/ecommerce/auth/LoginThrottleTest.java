package com.araskos.ecommerce.auth;

import com.araskos.ecommerce.common.TooManyAttemptsException;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LoginThrottleTest {

    private Instant now = Instant.parse("2026-11-29T12:00:00Z");
    private final LoginThrottle throttle = new LoginThrottle(new Clock() {
        @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(java.time.ZoneId zone) { return this; }
        @Override public Instant instant() { return now; }
    });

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
}
