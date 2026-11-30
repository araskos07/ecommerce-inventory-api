package com.araskos.ecommerce;

import com.araskos.ecommerce.auth.AuthService;
import com.araskos.ecommerce.auth.dto.LoginRequest;
import com.araskos.ecommerce.session.ClientInfo;
import com.araskos.ecommerce.staff.StaffService;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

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
        staffService.resetPassword(id, "Newpass456y");
        staffService.changeRole(id, Role.SALES);
        String hashAfterReset = column("password_hash", id);
        go.countDown();

        assertThatThrownBy(() -> signIn.get(60, TimeUnit.SECONDS)).isInstanceOf(ExecutionException.class);
        assertThat(column("role", id)).isEqualTo("SALES");
        assertThat(column("password_hash", id)).isEqualTo(hashAfterReset);
        assertThat(jdbc.queryForObject("select count(*) from user_sessions where user_id = ? and revoked_datetime is null",
                Long.class, id)).isZero();
    }

    // ---------- helpers ----------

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
