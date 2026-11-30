package com.araskos.ecommerce.approval;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;

class ApprovalWindowTest {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");

    @Test
    void theWindowStaysTwentyFourRealHoursAcrossTheSpringDaylightSavingChange() {
        // Clocks went from 02:00 to 03:00 on 29 March 2026; 12:00 CEST that day is 10:00 UTC
        var window = new ApprovalWindow(null, null, Clock.fixed(Instant.parse("2026-03-29T10:00:00Z"), BERLIN));

        // 24 hours earlier is 10:00 UTC on 28 March, which was 11:00 in Berlin (not 12:00, only 23 hours ago)
        assertThat(window.start()).isEqualTo(LocalDateTime.of(2026, 3, 28, 11, 0));
    }

    @Test
    void theWindowStaysTwentyFourRealHoursAcrossTheAutumnDaylightSavingChange() {
        // Clocks went from 03:00 back to 02:00 on 25 October 2026; 12:00 CET that day is 11:00 UTC
        var window = new ApprovalWindow(null, null, Clock.fixed(Instant.parse("2026-10-25T11:00:00Z"), BERLIN));

        assertThat(window.start()).isEqualTo(LocalDateTime.of(2026, 10, 24, 13, 0));
    }

    @Test
    void supplierNamesAreFoldedFullyNotOnlyLowerCased() {
        assertThat(ApprovalWindow.supplierKey("Straße Logistik")).isEqualTo(ApprovalWindow.supplierKey("STRASSE LOGISTIK"));
        assertThat(ApprovalWindow.supplierKey("ΟΔΟΣ")).isEqualTo(ApprovalWindow.supplierKey("οδοσ"));
    }

    @Test
    void punctuationOnlyNamesAreNormalisedToo() {
        assertThat(ApprovalWindow.supplierKey("...")).isEqualTo(ApprovalWindow.supplierKey("．．．"))
                .isEqualTo(ApprovalWindow.supplierKey(" .	. . ")).isNotEqualTo(ApprovalWindow.supplierKey("!!!"));
    }
}
