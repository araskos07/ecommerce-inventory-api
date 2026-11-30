package com.araskos.ecommerce;

import com.araskos.ecommerce.auth.AuthService;
import com.araskos.ecommerce.auth.dto.LoginRequest;
import com.araskos.ecommerce.category.CategoryService;
import com.araskos.ecommerce.category.dto.CategoryRequest;
import com.araskos.ecommerce.common.AuthenticationFailedException;
import com.araskos.ecommerce.common.BusinessException;
import com.araskos.ecommerce.order.OrderRepository;
import com.araskos.ecommerce.order.OrderService;
import com.araskos.ecommerce.order.dto.OrderRequest;
import com.araskos.ecommerce.product.ProductRepository;
import com.araskos.ecommerce.product.ProductService;
import com.araskos.ecommerce.product.dto.ProductRequest;
import com.araskos.ecommerce.session.ClientInfo;
import com.araskos.ecommerce.staff.StaffService;
import com.araskos.ecommerce.stock.StockService;
import com.araskos.ecommerce.user.Role;
import com.araskos.ecommerce.user.UserRepository;
import com.araskos.ecommerce.user.UserService;
import com.araskos.ecommerce.user.dto.CreateUserRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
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
 * Two people changing the same record at the same moment. Each test replays one interleaving
 * deterministically: the slower transaction makes the service's first read, waits on a latch while the
 * other change commits, and then runs the real service method in that same transaction, so it works on
 * the copy it read before the other change.
 */
@SpringBootTest
class ConcurrencyRegressionTests {

    @Autowired
    private UserService userService;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private AuthService authService;

    @Autowired
    private StaffService staffService;

    @Autowired
    private com.araskos.ecommerce.auth.reset.PasswordResetService passwordResets;

    @Autowired
    private OrderService orderService;

    @Autowired
    private OrderRepository orderRepository;

    @Autowired
    private ProductService productService;

    @Autowired
    private ProductRepository productRepository;

    @Autowired
    private StockService stockService;

    @Autowired
    private CategoryService categoryService;

    @Autowired
    private com.araskos.ecommerce.purchase.PurchaseService purchaseService;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private JdbcTemplate jdbc;

    private TransactionTemplate tx;
    private ExecutorService pool;

    @BeforeEach
    void setUp() {
        tx = new TransactionTemplate(transactionManager);
        pool = Executors.newCachedThreadPool();
    }

    @AfterEach
    void tearDown() {
        pool.shutdownNow();
    }

    @Test
    void signInThatStartedBeforeAPasswordResetDoesNotRestoreTheOldPasswordOrRole() throws Exception {
        String email = unique("reset");
        Long id = userService.create(new CreateUserRequest("Reset", "Victim", email, null, "Oldpass123x", Role.MANAGER)).id();
        CountDownLatch read = new CountDownLatch(1);
        CountDownLatch go = new CountDownLatch(1);
        Future<?> signIn = pool.submit(() -> tx.execute(status -> {
            // The sign-in has loaded the account and is still checking the password...
            userRepository.findByEmailIgnoreCaseAndDeletedAtIsNull(email).orElseThrow();
            read.countDown();
            await(go);
            return authService.login(new LoginRequest(email, "Oldpass123x"), new ClientInfo("10.90.0.1", "test"));
        }));
        assertThat(read.await(30, TimeUnit.SECONDS)).isTrue();
        // ...while the owner resets the password and demotes the account
        String link = passwordResets.issue(userRepository.findById(id).orElseThrow(), null).token();
        passwordResets.complete(link, "Newpass456y");
        staffService.changeRole(id, Role.SALES);
        String hashAfterReset = column("password_hash", id);
        go.countDown();

        assertThatThrownBy(() -> signIn.get(60, TimeUnit.SECONDS)).isInstanceOf(ExecutionException.class);
        assertThat(column("role", id)).isEqualTo("SALES");
        assertThat(column("password_hash", id)).isEqualTo(hashAfterReset);
        assertThat(jdbc.queryForObject("select count(*) from user_sessions where user_id = ? and revoked_datetime is null",
                Long.class, id)).isZero();
    }

    @Test
    void secondCancelWorkingOnAnOutdatedOrderDoesNotReturnTheStockTwice() throws Exception {
        long productId = productWithStock(10);
        long orderId = order(productId, 4);
        Future<?> late = runAfterReading(orderId, () -> orderService.cancel(orderId));
        orderService.cancel(orderId);
        release();

        assertThatThrownBy(() -> late.get(60, TimeUnit.SECONDS)).isInstanceOf(ExecutionException.class);
        assertThat(stockOf(productId)).isEqualTo(10);
        assertThat(orderStatus(orderId)).isEqualTo("CANCELLED");
        assertThat(jdbc.queryForObject("select count(*) from stock_movements where product_id = ? and type = 'SALE_CANCEL'",
                Long.class, productId)).isEqualTo(1);
    }

    @Test
    void completeWorkingOnAnOutdatedOrderCannotMarkACancelledOrderCompleted() throws Exception {
        long productId = productWithStock(10);
        long orderId = order(productId, 4);
        Future<?> late = runAfterReading(orderId, () -> orderService.complete(orderId));
        orderService.cancel(orderId);
        release();

        assertThatThrownBy(() -> late.get(60, TimeUnit.SECONDS)).isInstanceOf(ExecutionException.class);
        assertThat(orderStatus(orderId)).isEqualTo("CANCELLED");
        assertThat(stockOf(productId)).isEqualTo(10);
    }

    @Test
    void imageSavedFromAnOutdatedProductDoesNotUndoAPriceChange() throws Exception {
        long id = productWithStock(0);
        String sku = jdbc.queryForObject("select sku from products where id = ?", String.class, id);
        CountDownLatch read = new CountDownLatch(1);
        CountDownLatch go = new CountDownLatch(1);
        Future<?> image = pool.submit(() -> tx.execute(status -> {
            productRepository.findByIdAndDeletedAtIsNull(id).orElseThrow();
            read.countDown();
            await(go);
            return productService.setImage(id, "/uploads/products/" + id + "-new.png");
        }));
        assertThat(read.await(30, TimeUnit.SECONDS)).isTrue();
        productService.update(id, new ProductRequest("Item " + sku, sku, null, null, new BigDecimal("20.00"), null));
        go.countDown();

        assertThatThrownBy(() -> image.get(60, TimeUnit.SECONDS)).isInstanceOf(ExecutionException.class);
        assertThat(jdbc.queryForObject("select current_price from products where id = ?", BigDecimal.class, id))
                .isEqualByComparingTo("20.00");
    }

    @Test
    void twoOwnersDemotingEachOtherAtTheSameTimeLeaveOneOwner() throws Exception {
        Long a = userService.create(new CreateUserRequest("Owner", "A", unique("owner-a"), null, "Secret123x", Role.OWNER)).id();
        Long b = userService.create(new CreateUserRequest("Owner", "B", unique("owner-b"), null, "Secret123x", Role.OWNER)).id();
        // A and B are the only owners of the shop
        jdbc.update("update users set role = 'MANAGER' where role = 'OWNER' and id not in (?, ?)", a, b);
        CountDownLatch demoted = new CountDownLatch(1);
        CountDownLatch go = new CountDownLatch(1);
        Future<?> aDemotesB = pool.submit(() -> tx.execute(status -> {
            staffService.changeRole(b, Role.MANAGER);
            demoted.countDown();
            await(go);
            return null;
        }));
        assertThat(demoted.await(30, TimeUnit.SECONDS)).isTrue();
        // B demotes A while A's change is not committed yet; give it time to get as far as it can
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
        assertThat(userRepository.countByRoleAndDeletedAtIsNull(Role.OWNER)).isEqualTo(1);
        assertThat(column("role", a)).isEqualTo("OWNER");
    }

    @Test
    void signInWithTheOldPasswordDuringAPasswordChangeLeavesNoSessionBehind() throws Exception {
        String email = unique("change");
        Long id = userService.create(new CreateUserRequest("Change", "Self", email, null, "Oldpass123x", Role.MANAGER)).id();
        authService.login(new LoginRequest(email, "Oldpass123x"), new ClientInfo("10.90.1.1", "test"));
        String current = activeSessions(id).getFirst();
        CountDownLatch changed = new CountDownLatch(1);
        CountDownLatch go = new CountDownLatch(1);
        Future<?> change = pool.submit(() -> tx.execute(status -> {
            authService.changePassword(id, current, "Oldpass123x", "Newpass456y");
            changed.countDown();
            await(go);
            return null;
        }));
        assertThat(changed.await(30, TimeUnit.SECONDS)).isTrue();
        // A sign-in with the old password while the change has not committed yet
        Future<?> signIn = pool.submit(() -> authService.login(new LoginRequest(email, "Oldpass123x"), new ClientInfo("10.90.1.2", "test")));
        settle(signIn);
        go.countDown();
        change.get(60, TimeUnit.SECONDS);
        outcome(signIn);

        assertThat(activeSessions(id)).containsExactly(current);
    }

    @Test
    void cancellationRequestAndCompletionAtTheSameTimeNeverLeaveACompletedOrderWithAPendingCancellation() throws Exception {
        long productId = productWithStock(10);
        long orderId = order(productId, 2);
        Long salesId = userService.create(new CreateUserRequest("Sales", "Person", unique("sales"), null, "Secret123x", Role.SALES)).id();
        CountDownLatch checked = new CountDownLatch(1);
        CountDownLatch go = new CountDownLatch(1);
        Future<?> complete = pool.submit(() -> tx.execute(status -> {
            // Completion has checked that no cancellation is waiting, but has not committed yet
            orderService.complete(orderId);
            checked.countDown();
            await(go);
            return null;
        }));
        assertThat(checked.await(30, TimeUnit.SECONDS)).isTrue();
        Future<?> request = pool.submit(() -> {
            signInAs(salesId, Role.SALES);
            try {
                return orderService.requestCancel(orderId, "Customer changed their mind");
            } finally {
                SecurityContextHolder.clearContext();
            }
        });
        settle(request);
        go.countDown();
        outcome(complete);
        outcome(request);

        boolean completed = "COMPLETED".equals(orderStatus(orderId));
        boolean cancellationPending = jdbc.queryForObject("select count(*) from approval_requests where type = 'ORDER_CANCEL' "
                + "and target_id = ? and status = 'PENDING'", Long.class, orderId) > 0;
        assertThat(completed && cancellationPending).as("completed order with a pending cancellation").isFalse();
        assertThat(completed || cancellationPending).isTrue();
    }

    @Test
    void deactivationAndPasswordChangeOfTheSameAccountDoNotDeadlock() throws Exception {
        String email = unique("deactivated");
        Long id = userService.create(new CreateUserRequest("Leaving", "Manager", email, null, "Oldpass123x", Role.MANAGER)).id();
        authService.login(new LoginRequest(email, "Oldpass123x"), new ClientInfo("10.90.2.1", "test"));
        String laptop = activeSessions(id).getFirst();
        authService.login(new LoginRequest(email, "Oldpass123x"), new ClientInfo("10.90.2.2", "test"));
        CountDownLatch deactivated = new CountDownLatch(1);
        CountDownLatch go = new CountDownLatch(1);
        Future<?> deactivate = pool.submit(() -> tx.execute(status -> {
            staffService.deactivate(id);
            deactivated.countDown();
            await(go);
            return null;
        }));
        assertThat(deactivated.await(30, TimeUnit.SECONDS)).isTrue();
        // The manager changes their password while the deactivation has not committed yet
        Future<?> change = pool.submit(() -> {
            authService.changePassword(id, laptop, "Oldpass123x", "Newpass456y");
            return null;
        });
        settle(change);
        go.countDown();

        assertThat(outcome(deactivate)).isEqualTo("ok");
        assertThat(outcome(change)).isIn("ok", "ObjectOptimisticLockingFailureException");
        assertThat(activeSessions(id)).isEmpty();
    }

    @Test
    void twoCategoriesMovedUnderEachOtherAtTheSameTimeDoNotFormALoop() throws Exception {
        String n = UUID.randomUUID().toString().substring(0, 6);
        long a = categoryService.create(new CategoryRequest("Loop A " + n, null, null)).id();
        long b = categoryService.create(new CategoryRequest("Loop B " + n, null, null)).id();
        CountDownLatch moved = new CountDownLatch(1);
        CountDownLatch go = new CountDownLatch(1);
        Future<?> aUnderB = pool.submit(() -> tx.execute(status -> {
            categoryService.update(a, new CategoryRequest("Loop A " + n, null, b));
            moved.countDown();
            await(go);
            return null;
        }));
        assertThat(moved.await(30, TimeUnit.SECONDS)).isTrue();
        Future<?> bUnderA = pool.submit(() -> categoryService.update(b, new CategoryRequest("Loop B " + n, null, a)));
        settle(bUnderA);
        go.countDown();
        aUnderB.get(60, TimeUnit.SECONDS);

        assertThat(outcome(bUnderA)).isEqualTo("IllegalArgumentException");
        assertThat(parentOf(a)).isEqualTo(b);
        assertThat(parentOf(b)).isNull();
    }

    @Test
    void parallelWrongPasswordsCannotGetPastTheFailedSignInLimit() throws Exception {
        String email = unique("guessed");
        userService.create(new CreateUserRequest("Guessed", "Account", email, null, "Secret123x", Role.SALES));
        String ip = "10.91." + (int) (Math.random() * 250) + "." + (int) (Math.random() * 250);
        ClientInfo client = new ClientInfo(ip, "test");
        for (int i = 0; i < 4; i++) {
            assertThatThrownBy(() -> authService.login(new LoginRequest(email, "Wrong123x!"), client))
                    .isInstanceOf(AuthenticationFailedException.class);
        }
        // Ten more guesses at the same moment: only one of them may still be checked
        CountDownLatch start = new CountDownLatch(1);
        List<Future<String>> guesses = new java.util.ArrayList<>();
        for (int i = 0; i < 10; i++) {
            guesses.add(pool.submit(() -> {
                await(start);
                try {
                    authService.login(new LoginRequest(email, "Wrong" + UUID.randomUUID()), client);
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
    }

    // ---------- helpers ----------

    private Long parentOf(long categoryId) {
        return jdbc.queryForObject("select parent_category_id from categories where id = ?", Long.class, categoryId);
    }


    @Test
    void twoSmallAdjustmentsOfOneProductByOnePersonAtOnceCannotBothStayUnderTheLimit() throws Exception {
        long productId = productWithStock(100);
        Long warehouseId = userService.create(new CreateUserRequest("Split", "Adjuster", unique("split"), null, "Secret123x", Role.WAREHOUSE)).id();
        var request = new com.araskos.ecommerce.stock.dto.StockAdjustmentRequest(productId, -10, "Recount");
        CountDownLatch applied = new CountDownLatch(1);
        CountDownLatch go = new CountDownLatch(1);
        Future<StockService.AdjustmentResult> first = pool.submit(() -> as(warehouseId, Role.WAREHOUSE, () -> tx.execute(status -> {
            // The first adjustment is applied (10 units, under the limit of 15) but not committed yet
            var result = stockService.adjust(request);
            applied.countDown();
            await(go);
            return result;
        })));
        assertThat(applied.await(30, TimeUnit.SECONDS)).isTrue();
        Future<StockService.AdjustmentResult> second = pool.submit(() -> as(warehouseId, Role.WAREHOUSE, () -> stockService.adjust(request)));
        settle(second);
        go.countDown();

        assertThat(first.get(60, TimeUnit.SECONDS).movement()).isNotNull();
        var late = second.get(60, TimeUnit.SECONDS);
        assertThat(late.movement()).isNull();
        assertThat(late.approval().summary()).endsWith("(24-hour total: 20 units)");
        assertThat(stockOf(productId)).isEqualTo(90);
    }

    @Test
    void twoSmallPurchasesFromOneSupplierByOnePersonAtOnceCannotBothStayUnderTheLimit() throws Exception {
        long a = productWithStock(0);
        long b = productWithStock(0);
        Long warehouseId = userService.create(new CreateUserRequest("Split", "Buyer", unique("buyer"), null, "Secret123x", Role.WAREHOUSE)).id();
        String supplier = "Parallel Supplies " + UUID.randomUUID().toString().substring(0, 6);
        CountDownLatch booked = new CountDownLatch(1);
        CountDownLatch go = new CountDownLatch(1);
        Future<String> first = pool.submit(() -> as(warehouseId, Role.WAREHOUSE, () -> tx.execute(status -> {
            // €1500 from the supplier, under the limit of €2500, booked but not committed yet
            String result = purchase(supplier, a).status().name();
            booked.countDown();
            await(go);
            return result;
        })));
        assertThat(booked.await(30, TimeUnit.SECONDS)).isTrue();
        Future<String> second = pool.submit(() -> as(warehouseId, Role.WAREHOUSE, () -> purchase(supplier, b).status().name()));
        settle(second);
        go.countDown();

        assertThat(first.get(60, TimeUnit.SECONDS)).isEqualTo("RECEIVED");
        assertThat(second.get(60, TimeUnit.SECONDS)).isEqualTo("PENDING_APPROVAL");
        assertThat(stockOf(b)).isZero();
    }

    private com.araskos.ecommerce.purchase.dto.PurchaseResponse purchase(String supplier, long productId) {
        return purchaseService.create(new com.araskos.ecommerce.purchase.dto.PurchaseRequest(supplier, null, null, null,
                List.of(new com.araskos.ecommerce.purchase.dto.PurchaseRequest.Item(productId, 10, new BigDecimal("150.00")))));
    }

    private static <T> T as(Long userId, Role role, java.util.function.Supplier<T> work) {
        signInAs(userId, role);
        try {
            return work.get();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    /** Runs the current thread as this staff member, the way a signed-in request would. */
    private static void signInAs(Long userId, Role role) {
        Jwt jwt = Jwt.withTokenValue("test").header("alg", "none").subject(String.valueOf(userId)).claim("name", "Test " + role.label()).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt,
                role.permissions().stream().map(p -> new SimpleGrantedAuthority(p.name())).toList()));
    }


    /** Gives a call that should be waiting for a lock a moment to get as far as it can. */
    private static void settle(Future<?> future) {
        try {
            future.get(1, TimeUnit.SECONDS);
        } catch (TimeoutException | ExecutionException waitingOrFailed) {
            // either is fine here; the outcome is checked afterwards
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** "ok", or the simple class name of the exception the call ended with. */
    private static String outcome(Future<?> future) throws Exception {
        try {
            future.get(60, TimeUnit.SECONDS);
            return "ok";
        } catch (ExecutionException e) {
            return e.getCause().getClass().getSimpleName();
        }
    }

    private List<String> activeSessions(Long userId) {
        return jdbc.queryForList("select id from user_sessions where user_id = ? and revoked_datetime is null order by created_datetime",
                String.class, userId);
    }


    private CountDownLatch lateRead;
    private CountDownLatch lateGo;

    /** Starts a transaction that loads the order, then waits for {@link #release} before running the action. */
    private Future<?> runAfterReading(long orderId, Runnable action) throws InterruptedException {
        lateRead = new CountDownLatch(1);
        lateGo = new CountDownLatch(1);
        Future<?> future = pool.submit(() -> tx.execute(status -> {
            orderRepository.findActiveWithDetails(orderId).orElseThrow();
            lateRead.countDown();
            await(lateGo);
            action.run();
            return null;
        }));
        assertThat(lateRead.await(30, TimeUnit.SECONDS)).isTrue();
        return future;
    }

    private void release() {
        lateGo.countDown();
    }

    private long productWithStock(int quantity) {
        String sku = "C-" + UUID.randomUUID().toString().substring(0, 8);
        long id = productService.create(new ProductRequest("Item " + sku, sku, null, null, new BigDecimal("10.00"), null)).id();
        if (quantity > 0) {
            stockService.applyAdjustment(id, quantity, "Opening stock");
        }
        return id;
    }

    private long order(long productId, int quantity) {
        String email = unique("customer");
        Long customerId = userService.create(new CreateUserRequest("Some", "Customer", email, null, "Customer123!", Role.CUSTOMER)).id();
        return orderService.create(new OrderRequest(customerId, null, null, List.of(new OrderRequest.Item(productId, quantity)))).id();
    }

    private int stockOf(long productId) {
        return jdbc.queryForObject("select quantity from stocks where product_id = ?", Integer.class, productId);
    }

    private String orderStatus(long orderId) {
        return jdbc.queryForObject("select status from orders where id = ?", String.class, orderId);
    }

    private String column(String name, Long userId) {
        return jdbc.queryForObject("select " + name + " from users where id = ?", String.class, userId);
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(30, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Timed out waiting for the other transaction");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static String unique(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8) + "@test.local";
    }
}
