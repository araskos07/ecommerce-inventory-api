package com.araskos.ecommerce.backup;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PgDumpRunnerTest {

    @Test
    void refusesARelativeExecutablePath() {
        assertThatThrownBy(() -> new PgDumpRunner("jdbc:postgresql://db:5432/app", "u", "p", "pg_dump"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("absolute");
    }
}
