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

    @Autowired
    private com.araskos.ecommerce.report.ReportService reportService;

    @Autowired
    private com.araskos.ecommerce.purchase.PurchaseService purchaseService;

    @Autowired
    private com.araskos.ecommerce.stock.StockService stockService;

    @Autowired
    private com.araskos.ecommerce.product.ProductService productService;

    @Autowired
    private com.araskos.ecommerce.dashboard.DashboardService dashboardService;

    @Autowired
    private com.araskos.ecommerce.user.CustomerController customerController;

    @Test
    void migrationsMatchTheEntitiesAndTheDemoShopLoads() {
        // Versioned migrations only; Flyway also lists the creation of the schema itself
        var migrations = Arrays.stream(flyway.info().applied()).filter(m -> m.getVersion() != null).toList();
        assertThat(migrations).extracting(m -> m.getVersion().getVersion())
                .containsExactly("1", "2", "3", "4", "5", "6", "7", "8", "9", "10", "11", "12", "12.1", "13", "14");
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

    @Test
    void listsReportsAndSearchesCanUseTheirIndexes() {
        assertThat(jdbc.queryForObject("select count(*) from pg_extension where extname = 'pg_trgm'", Long.class)).isEqualTo(1);
        String plans = new TransactionTemplate(transactionManager).execute(status -> {
            jdbc.execute("set local enable_seqscan = off");
            String lists = String.join(" | ", List.of(
                    // The orders list filtered by status, newest first, and the cancelled count of the sales report
                    explain("select id from depotly.orders where deleted_datetime is null and status = 'CANCELLED'"
                            + " order by created_datetime desc limit 25"),
                    explain("select * from depotly.buying where deleted_datetime is null order by purchase_date desc, id desc limit 25"),
                    explain("select * from depotly.stock_movements order by created_datetime desc, id desc limit 50")));
            // Searches for a word anywhere in a name are answered from the trigram indexes (bitmap scans)
            jdbc.execute("set local enable_indexscan = off");
            return lists + " | " + String.join(" | ", List.of(
                    // (without the "not removed" condition, which the small partial SKU index would answer instead)
                    explain("select * from depotly.products where name ilike '%cable%' or sku ilike '%cable%'"),
                    explain("select * from depotly.buying where deleted_datetime is null"
                            + " and (supplier_name ilike '%supply%' or invoice_number ilike '%supply%')")));
        });
        assertThat(plans).contains("ix_orders_status_created", "ix_buying_date", "ix_stock_movements_created",
                "ix_products_name_trgm", "ix_products_sku_trgm", "ix_buying_supplier_trgm");
    }

    @Test
    void databaseTotalsMatchTheRowsOnPostgres() {
        java.time.LocalDate to = java.time.LocalDate.now();
        java.time.LocalDate from = to.minusDays(89);
        var report = reportService.sales(from, to);
        java.math.BigDecimal revenue = jdbc.queryForObject("select sum(total_amount) from depotly.orders where deleted_datetime is null"
                + " and status <> 'CANCELLED' and created_datetime >= ? and created_datetime < ?", java.math.BigDecimal.class,
                from.atStartOfDay(), to.plusDays(1).atStartOfDay());
        Integer units = jdbc.queryForObject("select sum(d.quantity) from depotly.orders_detail d join depotly.orders o on o.id = d.order_id"
                + " where o.deleted_datetime is null and o.status <> 'CANCELLED' and o.created_datetime >= ? and o.created_datetime < ?",
                Integer.class, from.atStartOfDay(), to.plusDays(1).atStartOfDay());
        assertThat(report.revenue()).isEqualTo(revenue);
        assertThat(report.unitsSold()).isEqualTo(units);
        assertThat(report.byMonth().stream().map(s -> s.revenue()).reduce(java.math.BigDecimal.ZERO, java.math.BigDecimal::add))
                .isEqualByComparingTo(revenue);
        assertThat(report.cancelledOrders()).isEqualTo(jdbc.queryForObject("select count(*) from depotly.orders where deleted_datetime is null"
                + " and status = 'CANCELLED' and created_datetime >= ? and created_datetime < ?", Integer.class,
                from.atStartOfDay(), to.plusDays(1).atStartOfDay()));

        var page = org.springframework.data.domain.PageRequest.of(0, 5);
        assertThat(purchaseService.search(null, null, "", page).totalElements())
                .isEqualTo(jdbc.queryForObject("select count(*) from depotly.buying where deleted_datetime is null", Long.class));
        assertThat(purchaseService.search(com.araskos.ecommerce.purchase.PurchaseStatus.RECEIVED, from, "", page).content()).isNotEmpty();
        assertThat(stockService.search("", true, true, page).totalElements()).isEqualTo(stockService.summary().lowStock());
        assertThat(stockService.getMovements(null, "", page).content()).hasSize(5);
        var jwt = org.springframework.security.oauth2.jwt.Jwt.withTokenValue("test").header("alg", "none").subject("1")
                .claim("name", "Owner").build();
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(
                new org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken(jwt,
                        Role.OWNER.permissions().stream().map(p -> new org.springframework.security.core.authority.SimpleGrantedAuthority(p.name())).toList()));
        try {
            var dashboard = dashboardService.getSummary();
            assertThat(dashboard.recentOrders()).hasSize(6);
            assertThat(dashboard.salesLast14Days()).hasSize(14);
            assertThat(dashboard.revenueLast30Days()).isEqualByComparingTo(jdbc.queryForObject("select coalesce(sum(total_amount), 0)"
                    + " from depotly.orders where deleted_datetime is null and status <> 'CANCELLED' and created_datetime >= ?",
                    java.math.BigDecimal.class, to.minusDays(29).atStartOfDay()));
            assertThat(customerController.top("recent", 5).top()).hasSize(5);
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }
        // Case-insensitive search is done by the database, so the server's own language does not matter
        java.util.Locale original = java.util.Locale.getDefault();
        java.util.Locale.setDefault(java.util.Locale.forLanguageTag("tr-TR"));
        try {
            String name = jdbc.queryForObject("select name from depotly.products where deleted_datetime is null order by id limit 1", String.class);
            assertThat(productService.search(name.toUpperCase(java.util.Locale.ROOT), null, page).totalElements()).isPositive();
            assertThat(productService.search(name.toLowerCase(java.util.Locale.ROOT), null, page).totalElements()).isPositive();
        } finally {
            java.util.Locale.setDefault(original);
        }
        // Pattern characters in a search word match only themselves on PostgreSQL too
        assertThat(productService.search("%", null, page).content()).allMatch(p -> p.name().contains("%"));
        assertThat(productService.search("_", null, page).content()).allMatch(p -> p.name().contains("_") || p.sku().contains("_"));
        assertThat(purchaseService.search(null, null, "\\", page).content()).allMatch(p -> p.supplierName().contains("\\")
                || (p.invoiceNumber() != null && p.invoiceNumber().contains("\\")));
    }

    @Test
    void dayTotalsOfOnePersonAreCheckedUnderALockOnPostgres() throws Exception {
        Long warehouse = userService.create(new CreateUserRequest("Split", "Worker", unique(), null, "Secret123x", Role.WAREHOUSE)).id();
        String sku = "PG-" + UUID.randomUUID().toString().substring(0, 8);
        long product = productService.create(new com.araskos.ecommerce.product.dto.ProductRequest("Item " + sku, sku, null, null,
                new java.math.BigDecimal("10.00"), null)).id();
        stockService.applyAdjustment(product, 100, "Opening stock");
        var removal = new com.araskos.ecommerce.stock.dto.StockAdjustmentRequest(product, -10, "Recount");
        assertThat(as(warehouse, () -> stockService.adjust(removal)).movement()).isNotNull();
        assertThat(as(warehouse, () -> stockService.adjust(removal)).approval().summary()).endsWith("(24-hour total: 20 units)");

        String supplier = "Parallel " + sku;
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        ExecutorService pool = Executors.newCachedThreadPool();
        try {
            CountDownLatch booked = new CountDownLatch(1);
            CountDownLatch go = new CountDownLatch(1);
            Future<String> first = pool.submit(() -> as(warehouse, () -> tx.execute(status -> {
                String result = purchase(supplier, product).status().name();
                booked.countDown();
                try {
                    go.await(30, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return result;
            })));
            assertThat(booked.await(30, TimeUnit.SECONDS)).isTrue();
            Future<String> second = pool.submit(() -> as(warehouse, () -> purchase(supplier.toUpperCase(java.util.Locale.ROOT), product).status().name()));
            try {
                second.get(1, TimeUnit.SECONDS);
            } catch (TimeoutException | ExecutionException waiting) {
                // waiting for the first purchase's lock is what should happen
            }
            go.countDown();

            assertThat(first.get(60, TimeUnit.SECONDS)).isEqualTo("RECEIVED");
            assertThat(second.get(60, TimeUnit.SECONDS)).isEqualTo("PENDING_APPROVAL");
        } finally {
            pool.shutdownNow();
        }
        String plans = new TransactionTemplate(transactionManager).execute(status -> {
            jdbc.execute("set local enable_seqscan = off");
            return explain("select 1 from depotly.stock_movements where product_id = 1 and created_by = 1 and created_datetime >= now()")
                    + explain("select 1 from depotly.buying where created_by = 1 and supplier_key = 'a' and created_datetime >= now()");
        });
        assertThat(plans).contains("ix_stock_movements_product_author").contains("ix_buying_author_supplier");
    }

    @Test
    void rowsWrittenBeforeV12GetTheirAuthorAndSupplierKey() {
        // A second schema migrated up to V11, filled the way the old code wrote rows, then migrated further
        Flyway.configure().dataSource(jdbc.getDataSource()).schemas("backfill").target("11").load().migrate();
        String s = "backfill.";
        Long staff = jdbc.queryForObject("insert into " + s + "users (first_name, last_name, email, password_hash, role,"
                + " created_datetime, updated_datetime) values ('Old', 'Staff', 'old@test.local', 'x', 'WAREHOUSE', now(), now())"
                + " returning id", Long.class);
        Long manager = jdbc.queryForObject("insert into " + s + "users (first_name, last_name, email, password_hash, role,"
                + " created_datetime, updated_datetime) values ('Old', 'Manager', 'boss@test.local', 'x', 'MANAGER', now(), now())"
                + " returning id", Long.class);
        Long product = jdbc.queryForObject("insert into " + s + "products (name, sku, current_price, created_datetime, updated_datetime)"
                + " values ('Kettle', 'K-1', 10, now(), now()) returning id", Long.class);
        // A purchase received at once (known from the audit log) and one still waiting (known from its request)
        Long received = purchase(s, "Acme Ltd", "RECEIVED");
        jdbc.update("insert into " + s + "audit_logs (actor_id, actor_name, action, entity_type, entity_id, details, created_datetime)"
                + " values (?, 'Old Staff', 'purchase.create', 'Purchase', ?, 'Received goods', now())", staff, received);
        Long waiting = purchase(s, "ACME ltd.", "PENDING_APPROVAL");
        jdbc.update("insert into " + s + "approval_requests (type, status, target_id, summary, requested_by_id, requested_by_name,"
                + " created_datetime) values ('PURCHASE', 'PENDING', ?, 'Purchase', ?, 'Old Staff', now())", waiting, staff);
        // An adjustment made directly and one applied by the manager's approval of the staff member's request
        Long direct = movement(s, product, -4, 96, "now()");
        jdbc.update("insert into " + s + "audit_logs (actor_id, actor_name, action, entity_type, entity_id, details, created_datetime)"
                + " values (?, 'Old Staff', 'stock.adjust', 'Product', ?, 'Kettle -4 (now 96): Broken', now())", staff, product);
        Long approved = movement(s, product, -20, 76, "now() + interval '1 minute'");
        jdbc.update("insert into " + s + "approval_requests (type, status, target_id, quantity, summary, requested_by_id, requested_by_name,"
                + " decided_by_id, decided_by_name, decided_datetime, created_datetime) values ('STOCK_ADJUSTMENT', 'APPROVED', ?, -20,"
                + " 'Adjust Kettle by -20', ?, 'Old Staff', ?, 'Old Manager', now() + interval '1 minute', now())", product, staff, manager);
        jdbc.update("insert into " + s + "audit_logs (actor_id, actor_name, action, entity_type, entity_id, details, created_datetime)"
                + " values (?, 'Old Manager', 'stock.adjust', 'Product', ?, 'Kettle -20 (now 76): Count (approved request #1)',"
                + " now() + interval '1 minute')", manager, product);
        // Another product: a direct adjustment by someone else, same change, two seconds after an approved one
        Long other = jdbc.queryForObject("insert into " + s + "users (first_name, last_name, email, password_hash, role,"
                + " created_datetime, updated_datetime) values ('Other', 'Staff', 'other@test.local', 'x', 'WAREHOUSE', now(), now())"
                + " returning id", Long.class);
        Long toaster = jdbc.queryForObject("insert into " + s + "products (name, sku, current_price, created_datetime, updated_datetime)"
                + " values ('Toaster', 'T-1', 10, now(), now()) returning id", Long.class);
        Long approvedTwin = movement(s, toaster, -20, 80, "now() + interval '3 minutes'");
        jdbc.update("insert into " + s + "approval_requests (type, status, target_id, quantity, summary, requested_by_id, requested_by_name,"
                + " decided_by_id, decided_by_name, decided_datetime, created_datetime) values ('STOCK_ADJUSTMENT', 'APPROVED', ?, -20,"
                + " 'Adjust Toaster by -20', ?, 'Old Staff', ?, 'Old Manager', now() + interval '3 minutes', now())", toaster, staff, manager);
        Long directTwin = movement(s, toaster, -20, 60, "now() + interval '3 minutes 2 seconds'");
        jdbc.update("insert into " + s + "audit_logs (actor_id, actor_name, action, entity_type, entity_id, details, created_datetime)"
                + " values (?, 'Other Staff', 'stock.adjust', 'Product', ?, 'Toaster -20 (now 60): Dropped',"
                + " now() + interval '3 minutes 2 seconds')", other, toaster);
        // Enough old purchases for several pages of the supplier key backfill
        jdbc.update("insert into " + s + "buying (supplier_name, purchase_date, total_amount, status, created_datetime, updated_datetime)"
                + " select 'Bulk ' || g, current_date, 1, 'RECEIVED', now(), now() from generate_series(1, 1234) g");
        // An adjustment the system made leaves no trace and keeps no author
        Long untraced = movement(s, product, -1, 75, "now() + interval '2 minutes'");
        try {
            Flyway.configure().dataSource(jdbc.getDataSource()).schemas("backfill").load().migrate();

            assertThat(column(s + "buying", "created_by", received)).isEqualTo(String.valueOf(staff));
            assertThat(column(s + "buying", "created_by", waiting)).isEqualTo(String.valueOf(staff));
            String key = com.araskos.ecommerce.approval.ApprovalWindow.supplierKey("Acme Ltd");
            assertThat(column(s + "buying", "supplier_key", received)).isEqualTo(key);
            assertThat(column(s + "buying", "supplier_key", waiting)).isEqualTo(key);
            assertThat(jdbc.queryForObject("select count(*) from " + s + "buying where supplier_key is null", Long.class)).isZero();
            assertThat(column(s + "buying", "supplier_key", jdbc.queryForObject("select max(id) from " + s + "buying", Long.class)))
                    .isEqualTo(com.araskos.ecommerce.approval.ApprovalWindow.supplierKey("Bulk 1234"));
            assertThat(column(s + "stock_movements", "created_by", direct)).isEqualTo(String.valueOf(staff));
            assertThat(column(s + "stock_movements", "created_by", approved)).isEqualTo(String.valueOf(staff));
            assertThat(column(s + "stock_movements", "created_by", untraced)).isNull();
            // Two movements fit the approved request: it is not used, each falls back to its own audit entry
            assertThat(column(s + "stock_movements", "created_by", directTwin)).isEqualTo(String.valueOf(other));
            assertThat(column(s + "stock_movements", "created_by", approvedTwin)).isNull();
        } finally {
            jdbc.execute("drop schema backfill cascade");
        }
    }

    private Long purchase(String schema, String supplier, String status) {
        return jdbc.queryForObject("insert into " + schema + "buying (supplier_name, purchase_date, total_amount, status,"
                + " created_datetime, updated_datetime) values (?, current_date, 2000, ?, now(), now()) returning id", Long.class, supplier, status);
    }

    private Long movement(String schema, Long product, int change, int after, String at) {
        return jdbc.queryForObject("insert into " + schema + "stock_movements (product_id, type, quantity_change, quantity_after,"
                + " created_datetime) values (?, 'ADJUSTMENT', ?, ?, " + at + ") returning id", Long.class, product, change, after);
    }

    private String column(String table, String column, Long id) {
        return jdbc.queryForObject("select " + column + "::text from " + table + " where id = ?", String.class, id);
    }

    private com.araskos.ecommerce.purchase.dto.PurchaseResponse purchase(String supplier, long product) {
        return purchaseService.create(new com.araskos.ecommerce.purchase.dto.PurchaseRequest(supplier, null, null, null,
                List.of(new com.araskos.ecommerce.purchase.dto.PurchaseRequest.Item(product, 5, new java.math.BigDecimal("300.00")))));
    }

    private static <T> T as(Long userId, java.util.function.Supplier<T> work) {
        var jwt = org.springframework.security.oauth2.jwt.Jwt.withTokenValue("test").header("alg", "none")
                .subject(String.valueOf(userId)).claim("name", "Warehouse").build();
        org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(
                new org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken(jwt,
                        Role.WAREHOUSE.permissions().stream().map(p -> new org.springframework.security.core.authority.SimpleGrantedAuthority(p.name())).toList()));
        try {
            return work.get();
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
        }
    }

    private String explain(String sql) {
        return String.join(" ", jdbc.queryForList("explain (costs off) " + sql, String.class));
    }

    private static String unique() {
        return "owner-" + UUID.randomUUID().toString().substring(0, 8) + "@test.local";
    }
}
