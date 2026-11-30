package com.araskos.ecommerce;

import com.araskos.ecommerce.common.BusinessException;
import com.araskos.ecommerce.staff.StaffService;
import com.araskos.ecommerce.user.Role;
import com.araskos.ecommerce.user.UserService;
import com.araskos.ecommerce.user.dto.CreateUserRequest;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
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

    @Test
    void migrationsMatchTheEntitiesAndTheDemoShopLoads() {
        // Versioned migrations only; Flyway also lists the creation of the schema itself
        var migrations = Arrays.stream(flyway.info().applied()).filter(m -> m.getVersion() != null).toList();
        assertThat(migrations).extracting(m -> m.getVersion().getVersion()).containsExactly("1", "2", "3", "4", "5", "6", "7");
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

    private static String unique() {
        return "owner-" + UUID.randomUUID().toString().substring(0, 8) + "@test.local";
    }
}
