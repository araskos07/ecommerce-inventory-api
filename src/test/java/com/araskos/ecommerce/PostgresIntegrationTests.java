package com.araskos.ecommerce;

import com.araskos.ecommerce.auth.AuthService;
import com.araskos.ecommerce.auth.dto.LoginRequest;
import com.araskos.ecommerce.common.AuthenticationFailedException;
import com.araskos.ecommerce.common.BusinessException;
import com.araskos.ecommerce.common.TooManyAttemptsException;
import com.araskos.ecommerce.session.ClientInfo;
import com.araskos.ecommerce.session.SessionMaintenance;
import com.araskos.ecommerce.staff.StaffService;
import com.araskos.ecommerce.throttle.DatabaseCounterStore;
import com.araskos.ecommerce.throttle.HookedJdbcTemplate;
import com.araskos.ecommerce.user.Role;
import com.araskos.ecommerce.user.UserService;
import com.araskos.ecommerce.user.dto.CreateUserRequest;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Starts the application exactly as in production: a real PostgreSQL, the Flyway migrations creating the
 * schema, Hibernate validating every entity against it, and the demo data loaded through the services.
 * The other tests use a fast in-memory H2 database; this one proves that the real database works too.
 * Runs wherever Docker is available (always on GitHub Actions) and is skipped otherwise.
 */
@SpringBootTest(properties = {
        "spring.flyway.enabled=true",
        "spring.flyway.schemas=depotly",
        "spring.jpa.properties.hibernate.default_schema=depotly",
        "spring.jpa.hibernate.ddl-auto=validate",
        "app.demo-data.enabled=true"
})
@Testcontainers(disabledWithoutDocker = true)
class PostgresIntegrationTests {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    @Autowired
    private Flyway flyway;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private UserService userService;

    @Autowired
    private StaffService staffService;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private AuthService authService;

    @Autowired
    private SessionMaintenance sessionMaintenance;

    @Test
    void migrationsMatchTheEntitiesAndTheDemoShopLoads() {
        // Versioned migrations only; Flyway also lists the creation of the schema itself
        var migrations = Arrays.stream(flyway.info().applied()).filter(m -> m.getVersion() != null).toList();
        assertThat(migrations).extracting(m -> m.getVersion().getVersion()).containsExactly("1", "2", "3", "4", "5", "6", "7", "8", "9");
        assertThat(migrations).allMatch(m -> m.getState().isApplied() && !m.getState().isFailed());

        assertThat(jdbc.queryForObject("select count(*) from depotly.orders", Long.class)).isGreaterThan(300);
        assertThat(jdbc.queryForObject(
                "select count(*) from depotly.users where role <> 'CUSTOMER' and deleted_datetime is null", Long.class))
                .isEqualTo(4);
        // Stock levels never went negative while five months of history were simulated
        assertThat(jdbc.queryForObject("select count(*) from depotly.stocks where quantity < 0", Long.class)).isZero();
    }

    @Test
    void twoOwnersDemotingEachOtherAtTheSameTimeLeaveOneOwner() throws Exception {
        Long a = userService.create(new CreateUserRequest("Owner", "A", unique(), null, "Secret123x", Role.OWNER)).id();
        Long b = userService.create(new CreateUserRequest("Owner", "B", unique(), null, "Secret123x", Role.OWNER)).id();
        List<Long> others = jdbc.queryForList(
                "select id from depotly.users where role = 'OWNER' and id not in (?, ?)", Long.class, a, b);
        jdbc.update("update depotly.users set role = 'MANAGER' where role = 'OWNER' and id not in (?, ?)", a, b);
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        ExecutorService pool = Executors.newCachedThreadPool();
        try {
            CountDownLatch demoted = new CountDownLatch(1);
            CountDownLatch go = new CountDownLatch(1);
            Future<?> aDemotesB = pool.submit(() -> tx.execute(status -> {
                staffService.changeRole(b, Role.MANAGER);
                demoted.countDown();
                try {
                    go.await(30, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return null;
            }));
            assertThat(demoted.await(30, TimeUnit.SECONDS)).isTrue();
            Future<?> bDemotesA = pool.submit(() -> staffService.changeRole(a, Role.MANAGER));
            try {
                bDemotesA.get(1, TimeUnit.SECONDS);
            } catch (TimeoutException | ExecutionException waitingOrRefused) {
                // waiting for A's transaction (or already refused) is what should happen
            }
            go.countDown();
            aDemotesB.get(60, TimeUnit.SECONDS);

            assertThatThrownBy(() -> bDemotesA.get(60, TimeUnit.SECONDS)).isInstanceOf(ExecutionException.class)
                    .cause().isInstanceOf(BusinessException.class).hasMessage("The shop needs at least one owner");
            assertThat(jdbc.queryForObject("select role from depotly.users where id = ?", String.class, a)).isEqualTo("OWNER");
        } finally {
            pool.shutdownNow();
            // Put the demo shop back as it was
            others.forEach(id -> jdbc.update("update depotly.users set role = 'OWNER' where id = ?", id));
            jdbc.update("update depotly.users set deleted_datetime = now() where id in (?, ?)", a, b);
        }
    }

    @Test
    void twoInstancesOnOneDatabaseShareTheSignInLockAndTheNightlyCleanUp() throws Exception {
        String email = unique();
        userService.create(new CreateUserRequest("Shared", "Lock", email, null, "Secret123x", Role.SALES));
        ClientInfo client = new ClientInfo("10.93.0.1", "test");
        try (ConfigurableApplicationContext second = new SpringApplicationBuilder(EcommerceInventoryApiApplication.class)
                // Command-line arguments, so they win over the test configuration file
                .run("--server.port=0",
                        "--spring.datasource.url=" + postgres.getJdbcUrl(),
                        "--spring.datasource.username=" + postgres.getUsername(),
                        "--spring.datasource.password=" + postgres.getPassword(),
                        "--spring.flyway.enabled=true",
                        "--spring.flyway.schemas=depotly",
                        "--spring.jpa.properties.hibernate.default_schema=depotly",
                        "--spring.jpa.hibernate.ddl-auto=validate",
                        "--app.demo-data.enabled=false")) {
            AuthService one = authService;
            AuthService two = second.getBean(AuthService.class);
            for (int i = 0; i < 4; i++) {
                AuthService instance = i % 2 == 0 ? one : two;
                assertThatThrownBy(() -> instance.login(new LoginRequest(email, "Wrong123x!"), client))
                        .isInstanceOf(AuthenticationFailedException.class);
            }
            // Ten guesses at the same moment, spread over both instances: only one may still be checked
            ExecutorService pool = Executors.newFixedThreadPool(10);
            try {
                CountDownLatch start = new CountDownLatch(1);
                List<Future<String>> guesses = new java.util.ArrayList<>();
                for (int i = 0; i < 10; i++) {
                    AuthService instance = i % 2 == 0 ? one : two;
                    guesses.add(pool.submit(() -> {
                        start.await();
                        try {
                            instance.login(new LoginRequest(email, "Wrong" + UUID.randomUUID()), client);
                            return "ok";
                        } catch (RuntimeException e) {
                            return e.getClass().getSimpleName();
                        }
                    }));
                }
                start.countDown();
                List<String> results = new java.util.ArrayList<>();
                for (Future<String> guess : guesses) {
                    results.add(guess.get(60, TimeUnit.SECONDS));
                }
                assertThat(results).filteredOn("AuthenticationFailedException"::equals).hasSize(1);
                assertThat(results).filteredOn("TooManyAttemptsException"::equals).hasSize(9);
            } finally {
                pool.shutdownNow();
            }
            // The correct password does not help on either instance while the lock holds
            assertThatThrownBy(() -> two.login(new LoginRequest(email, "Secret123x"), client))
                    .isInstanceOf(TooManyAttemptsException.class);
            assertThat(jdbc.queryForList("select attempt_count from depotly.sign_in_attempts where email = ? and reason = 'LOCKED'",
                    Integer.class, email)).containsExactly(10);

            // The nightly clean-up runs on whichever instance takes the lock first; the other one skips it
            jdbc.update("update depotly.shedlock set lock_until = now() - interval '1 day' where name = 'session-maintenance'");
            second.getBean(SessionMaintenance.class).cleanUp();
            jdbc.update("insert into depotly.sign_in_attempts (email, success, reason, created_datetime)"
                    + " values (?, false, 'UNKNOWN_ACCOUNT', now() - interval '200 days')", email);
            sessionMaintenance.cleanUp();
            assertThat(jdbc.queryForObject("select count(*) from depotly.sign_in_attempts where email = ? and reason = 'UNKNOWN_ACCOUNT'",
                    Long.class, email)).isEqualTo(1);
        }
    }

    @Test
    void anAttemptTakenWhileAnotherIsGivenBackIsNotLost() throws Exception {
        HookedJdbcTemplate hooked = new HookedJdbcTemplate(jdbc.getDataSource());
        DatabaseCounterStore givingBack = new DatabaseCounterStore(hooked, transactionManager, "depotly");
        DatabaseCounterStore other = new DatabaseCounterStore(jdbc, transactionManager, "depotly");
        String key = "race:" + UUID.randomUUID();
        java.time.Instant now = java.time.Instant.now();
        java.time.Duration window = java.time.Duration.ofMinutes(15);
        other.take(key, 100, window, now);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<?>[] taking = new Future<?>[1];
            // A second sign-in takes an attempt from the same address right after the give-back's first statement
            hooked.afterFirst(sql -> true, sql -> {
                taking[0] = pool.submit(() -> other.take(key, 100, window, now));
                try {
                    taking[0].get(1500, TimeUnit.MILLISECONDS);
                } catch (TimeoutException waiting) {
                    // waiting for the give-back's row lock is what should happen
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
            });
            givingBack.giveBack(key);
            taking[0].get(30, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
        assertThat(other.get(key).count()).isEqualTo(1);
    }

    @Test
    void signInHistoryLookupsByAddressAndEmailUseAnIndex() {
        // The table is still small here, so the planner is told to prefer an index wherever one fits
        String plans = new TransactionTemplate(transactionManager).execute(status -> {
            jdbc.execute("set local enable_seqscan = off");
            return String.join(" | ", jdbc.queryForList("explain (costs off) select * from depotly.sign_in_attempts"
                            + " where lower(email) = 'a@b.c' and created_datetime > now() - interval '1 day'", String.class))
                    + " | " + String.join(" | ", jdbc.queryForList("explain (costs off) select * from depotly.sign_in_attempts"
                            + " where ip_address = '192.0.2.1' and created_datetime > now() - interval '1 day'", String.class));
        });
        assertThat(plans).contains("ix_sign_in_attempts_email").contains("ix_sign_in_attempts_ip");
    }

    private static String unique() {
        return "owner-" + UUID.randomUUID().toString().substring(0, 8) + "@test.local";
    }
}
