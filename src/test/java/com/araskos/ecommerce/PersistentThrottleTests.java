package com.araskos.ecommerce;

import com.araskos.ecommerce.auth.AuthService;
import com.araskos.ecommerce.auth.dto.LoginRequest;
import com.araskos.ecommerce.common.AuthenticationFailedException;
import com.araskos.ecommerce.common.TooManyAttemptsException;
import com.araskos.ecommerce.session.ClientInfo;
import com.araskos.ecommerce.session.SessionMaintenance;
import com.araskos.ecommerce.session.SignInAttemptRepository;
import com.araskos.ecommerce.throttle.CounterStore;
import com.araskos.ecommerce.throttle.DatabaseCounterStore;
import com.araskos.ecommerce.user.Role;
import com.araskos.ecommerce.user.UserService;
import com.araskos.ecommerce.user.dto.CreateUserRequest;
import com.araskos.ecommerce.web.RateLimiter;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Sign-in locks and the sign-in history live in the database, so they hold across a restart and across
 * several instances of the application sharing one database.
 */
@SpringBootTest
class PersistentThrottleTests {

    @Autowired
    private AuthService authService;

    @Autowired
    private UserService userService;

    @Autowired
    private SessionMaintenance maintenance;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DatabaseCounterStore store;

    @Autowired
    private SignInAttemptRepository attempts;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Test
    void aLockedAccountStaysLockedOnAnotherInstanceOfTheApplication() {
        String email = unique("locked");
        userService.create(new CreateUserRequest("Locked", "Out", email, null, "Secret123x", Role.SALES));
        ClientInfo client = new ClientInfo(randomIp(), "test");
        for (int i = 0; i < 5; i++) {
            assertThatThrownBy(() -> authService.login(new LoginRequest(email, "Wrong123x!"), client))
                    .isInstanceOf(AuthenticationFailedException.class);
        }

        // A second application started on the same database, as after a restart or behind a load balancer
        try (ConfigurableApplicationContext second = new SpringApplicationBuilder(EcommerceInventoryApiApplication.class)
                // Command-line arguments, so they win over the test configuration file; the schema is left as it is
                .run("--server.port=0", "--spring.jpa.hibernate.ddl-auto=none", "--spring.sql.init.mode=never")) {
            AuthService other = second.getBean(AuthService.class);
            assertThatThrownBy(() -> other.login(new LoginRequest(email, "Secret123x"), client))
                    .isInstanceOf(TooManyAttemptsException.class);
        }
    }

    @Test
    void refusedAttemptsWhileLockedAreKeptAsOneRow() {
        String email = unique("hammered");
        userService.create(new CreateUserRequest("Hammered", "Account", email, null, "Secret123x", Role.SALES));
        ClientInfo client = new ClientInfo(randomIp(), "test");
        for (int i = 0; i < 5; i++) {
            assertThatThrownBy(() -> authService.login(new LoginRequest(email, "Wrong123x!"), client))
                    .isInstanceOf(AuthenticationFailedException.class);
        }
        for (int i = 0; i < 10; i++) {
            assertThatThrownBy(() -> authService.login(new LoginRequest(email, "Wrong123x!"), client))
                    .isInstanceOf(TooManyAttemptsException.class);
        }

        assertThat(jdbc.queryForObject("select count(*) from sign_in_attempts where email = ? and reason = 'WRONG_PASSWORD'",
                Long.class, email)).isEqualTo(5);
        assertThat(jdbc.queryForList("select attempt_count from sign_in_attempts where email = ? and reason = 'LOCKED'",
                Integer.class, email)).containsExactly(10);
        // The security page still counts every refused attempt
        long failed = attempts.countAttempts(false, LocalDateTime.now().minusMinutes(5));
        assertThat(failed).isGreaterThanOrEqualTo(15);
    }

    @Test
    void databaseCountersAreAtomicAndOutliveTheStoreThatWroteThem() throws Exception {
        String key = "test:" + UUID.randomUUID();
        Instant now = Instant.now();
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<Boolean>> takes = new ArrayList<>();
            for (int i = 0; i < 12; i++) {
                takes.add(pool.submit(() -> {
                    start.await();
                    return store.take(key, 5, Duration.ofMinutes(15), now).taken();
                }));
            }
            start.countDown();
            int taken = 0;
            for (Future<Boolean> take : takes) {
                taken += take.get(30, TimeUnit.SECONDS) ? 1 : 0;
            }
            assertThat(taken).isEqualTo(5);
        } finally {
            pool.shutdownNow();
        }

        // A new store, as after a restart, reads the same counter
        CounterStore restarted = new DatabaseCounterStore(jdbc, transactionManager, "");
        assertThat(restarted.get(key).count()).isEqualTo(5);
        assertThat(restarted.take(key, 5, Duration.ofMinutes(15), now.plusSeconds(1)).taken()).isFalse();
        assertThat(restarted.findAtLeast("test:", 5, now.minusSeconds(1))).extracting(CounterStore.Counter::key).contains(key);
        restarted.giveBack(key);
        assertThat(store.get(key).count()).isEqualTo(4);
        // Once the window is over, the count starts again
        assertThat(restarted.take(key, 5, Duration.ofMinutes(15), now.plus(Duration.ofMinutes(15))).counter().count()).isEqualTo(1);
        restarted.remove(key);
        assertThat(store.get(key)).isNull();
    }

    @Test
    void theRequestLimitKeepsCountingAfterARestart() {
        String client = randomIp();
        Instant minute = Instant.ofEpochSecond(Instant.now().getEpochSecond() / 60 * 60);
        Clock clock = Clock.fixed(minute.plusSeconds(10), ZoneOffset.UTC);
        RateLimiter before = new RateLimiter(4, clock, store, 1);
        for (int i = 0; i < 3; i++) {
            assertThat(before.allow(client)).isTrue();
        }
        RateLimiter after = new RateLimiter(4, clock, new DatabaseCounterStore(jdbc, transactionManager, ""), 1);
        assertThat(after.allow(client)).isTrue();
        assertThat(after.allow(client)).isFalse();
        // The next minute is a new window
        RateLimiter nextMinute = new RateLimiter(4, Clock.offset(clock, Duration.ofMinutes(1)), store, 1);
        assertThat(nextMinute.allow(client)).isTrue();
    }

    @Test
    void oldCountersAreRemovedByTheCleanUp() {
        String key = "test:" + UUID.randomUUID();
        store.take(key, 5, Duration.ofMinutes(15), Instant.now().minus(Duration.ofDays(2)));
        lockHeldUntil(LocalDateTime.now().minusDays(1));
        maintenance.cleanUp();
        assertThat(store.get(key)).isNull();
    }

    @Test
    void refusedAttemptsDuringAnAddressLockAreCountedPerAccount() {
        String email = unique("real");
        Long userId = userService.create(new CreateUserRequest("Real", "Account", email, null, "Secret123x", Role.SALES)).id();
        ClientInfo client = new ClientInfo(randomIp(), "test");
        for (int i = 0; i < 20; i++) {
            String guess = unique("guess");
            assertThatThrownBy(() -> authService.login(new LoginRequest(guess, "Wrong123x!"), client))
                    .isInstanceOf(AuthenticationFailedException.class);
        }
        String stranger = unique("stranger");
        for (String who : List.of(stranger, email, unique("another"), email)) {
            assertThatThrownBy(() -> authService.login(new LoginRequest(who, "Wrong123x!"), client))
                    .isInstanceOf(TooManyAttemptsException.class);
        }

        // The account's refused attempts are its own, under its email and kept as long as its other attempts
        assertThat(jdbc.queryForList("select attempt_count from sign_in_attempts where reason = 'LOCKED' and user_id = ?",
                Integer.class, userId)).containsExactly(2);
        assertThat(jdbc.queryForObject("select email from sign_in_attempts where reason = 'LOCKED' and user_id = ?",
                String.class, userId)).isEqualTo(email);
        assertThat(jdbc.queryForList("select attempt_count from sign_in_attempts where reason = 'LOCKED'"
                + " and user_id is null and ip_address = ?", Integer.class, client.ip())).containsExactly(2);
    }

    @Test
    void failuresWithoutAnAccountGoAfterThirtyDaysTheRestAfterNinety() {
        String email = unique("kept");
        Long userId = userService.create(new CreateUserRequest("Kept", "Longer", email, null, "Secret123x", Role.SALES)).id();
        String unknown = unique("nobody");
        long anonymousOld = attempt(unknown, null, 40);
        long anonymousRecent = attempt(unknown, null, 20);
        long knownOld = attempt(email, userId, 40);
        long knownExpired = attempt(email, userId, 100);

        lockHeldUntil(LocalDateTime.now().minusDays(1));
        maintenance.cleanUp();

        assertThat(jdbc.queryForList("select id from sign_in_attempts where email in (?, ?)", Long.class, email, unknown))
                .containsExactlyInAnyOrder(anonymousRecent, knownOld)
                .doesNotContain(anonymousOld, knownExpired);
    }

    @Test
    void theCleanUpRunsOnlyOnOneInstanceAtATime() {
        String unknown = unique("waiting");
        long old = attempt(unknown, null, 200);
        // Another instance is running the clean-up right now, so this one leaves it alone
        lockHeldUntil(LocalDateTime.now().plusHours(1));
        try {
            maintenance.cleanUp();
            assertThat(jdbc.queryForList("select id from sign_in_attempts where id = ?", Long.class, old)).containsExactly(old);
        } finally {
            lockHeldUntil(LocalDateTime.now().minusDays(1));
        }
        maintenance.cleanUp();
        assertThat(jdbc.queryForList("select id from sign_in_attempts where id = ?", Long.class, old)).isEmpty();
    }

    /** Sets the clean-up's lock row as another instance would leave it. */
    private void lockHeldUntil(LocalDateTime until) {
        jdbc.execute("create table if not exists shedlock (name varchar(64) primary key, lock_until timestamp(3) not null,"
                + " locked_at timestamp(3) not null, locked_by varchar(255) not null)");
        Timestamp lockUntil = Timestamp.valueOf(until);
        Timestamp lockedAt = Timestamp.valueOf(LocalDateTime.now().minusDays(2));
        if (jdbc.update("update shedlock set lock_until = ?, locked_at = ?, locked_by = 'other' where name = 'session-maintenance'",
                lockUntil, lockedAt) == 0) {
            jdbc.update("insert into shedlock (name, lock_until, locked_at, locked_by) values ('session-maintenance', ?, ?, 'other')",
                    lockUntil, lockedAt);
        }
    }

    private long attempt(String email, Long userId, int daysAgo) {
        jdbc.update("insert into sign_in_attempts (email, user_id, success, reason, ip_address, created_datetime)"
                        + " values (?, ?, false, ?, '192.0.2.50', ?)",
                email, userId, userId == null ? "UNKNOWN_ACCOUNT" : "WRONG_PASSWORD",
                Timestamp.valueOf(LocalDateTime.now().minusDays(daysAgo)));
        return jdbc.queryForObject("select max(id) from sign_in_attempts where email = ?", Long.class, email);
    }

    private static String unique(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8) + "@test.local";
    }

    private static String randomIp() {
        return "10.92." + (int) (Math.random() * 250) + "." + (int) (Math.random() * 250);
    }
}
