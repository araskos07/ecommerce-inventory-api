package com.araskos.ecommerce.throttle;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.PlatformTransactionManager;

import javax.sql.DataSource;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Races between two sessions on one counter, replayed at an exact point. */
@SpringBootTest
class DatabaseCounterStoreRaceTests {

    @Autowired
    private DataSource dataSource;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Test
    void aCounterRemovedBetweenItsInsertAndItsLockIsCreatedAgain() {
        HookedJdbcTemplate jdbc = new HookedJdbcTemplate(dataSource);
        DatabaseCounterStore store = new DatabaseCounterStore(jdbc, transactionManager, "");
        String key = "race:" + UUID.randomUUID();
        Instant now = Instant.now();
        store.take(key, 5, Duration.ofMinutes(15), now);
        // A successful sign-in elsewhere removes the counter right after this attempt found it already there
        jdbc.afterFirst(sql -> sql.contains("on conflict do nothing"),
                sql -> jdbc.update("delete from auth_throttle where throttle_key = ?", key));

        CounterStore.Taken taken = store.take(key, 5, Duration.ofMinutes(15), now);

        assertThat(jdbc.fired()).isTrue();
        assertThat(taken.taken()).isTrue();
        assertThat(store.get(key).count()).isEqualTo(1);
    }
}
