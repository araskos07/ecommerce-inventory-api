package com.araskos.ecommerce;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;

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

    @Test
    void migrationsMatchTheEntitiesAndTheDemoShopLoads() {
        // Versioned migrations only; Flyway also lists the creation of the schema itself
        var migrations = Arrays.stream(flyway.info().applied()).filter(m -> m.getVersion() != null).toList();
        assertThat(migrations).extracting(m -> m.getVersion().getVersion()).containsExactly("1", "2", "3", "4", "5", "6");
        assertThat(migrations).allMatch(m -> m.getState().isApplied() && !m.getState().isFailed());

        assertThat(jdbc.queryForObject("select count(*) from depotly.orders", Long.class)).isGreaterThan(300);
        assertThat(jdbc.queryForObject(
                "select count(*) from depotly.users where role <> 'CUSTOMER' and deleted_datetime is null", Long.class))
                .isEqualTo(4);
        // Stock levels never went negative while five months of history were simulated
        assertThat(jdbc.queryForObject("select count(*) from depotly.stocks where quantity < 0", Long.class)).isZero();
    }
}
