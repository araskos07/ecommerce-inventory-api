package com.araskos.ecommerce.common;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class LogSanitizerTest {

    @Test
    void replacesEveryIsoControlCharacterIncludingCrAndLf() {
        StringBuilder input = new StringBuilder("GET /api/orders");
        int controls = 0;
        for (int c = Character.MIN_VALUE; c <= Character.MAX_VALUE; c++) {
            if (Character.isISOControl(c)) {
                input.append((char) c);
                controls++;
            }
        }
        assertThat(LogSanitizer.sanitize(input.toString()))
                .isEqualTo("GET /api/orders" + "_".repeat(controls));
    }

    @Test
    void capsLongValuesAndHandlesMissingValues() {
        assertThat(LogSanitizer.sanitize("x".repeat(300) + "\r\n")).isEqualTo("x".repeat(256));
        assertThat(LogSanitizer.sanitize(null)).isEqualTo("-");
        assertThat(LogSanitizer.sanitize("")).isEmpty();
    }
}
