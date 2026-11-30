package com.araskos.ecommerce.session;

import com.araskos.ecommerce.auth.AuthService;
import com.araskos.ecommerce.auth.SignIn;
import com.araskos.ecommerce.auth.dto.LoginRequest;
import com.araskos.ecommerce.user.Role;
import com.araskos.ecommerce.user.UserService;
import com.araskos.ecommerce.user.dto.CreateUserRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A refresh and a revocation of the same session at the same moment. The refresh runs the real service method
 * inside a transaction that stays open on a latch while the revocation is attempted, then commits. Whatever the
 * order, the revocation must win.
 */
@SpringBootTest
class SessionRaceTests {

    @Autowired private UserService userService;
    @Autowired private AuthService authService;
    @Autowired private RefreshTokenService refreshTokens;
    @Autowired private SessionService sessionService;
    @Autowired private UserSessionRepository sessions;
    @Autowired private JwtDecoder jwtDecoder;
    @Autowired private PlatformTransactionManager transactionManager;

    private ExecutorService pool;
    private TransactionTemplate tx;

    @BeforeEach
    void setUp() {
        pool = Executors.newCachedThreadPool();
        tx = new TransactionTemplate(transactionManager);
    }

    @AfterEach
    void tearDown() {
        pool.shutdownNow();
    }

    @Test
    void aRefreshRunningWhileTheSessionIsEndedCannotBringTheSessionBack() throws Exception {
        String email = "race-" + UUID.randomUUID() + "@shop.test";
        long userId = userService.create(new CreateUserRequest("Race", "Tester", email, null, "Secret123!", Role.SALES)).id();
        SignIn signIn = authService.login(new LoginRequest(email, "Secret123!"), new ClientInfo("10.91.0.1", "test"));
        String sessionId = jwtDecoder.decode(signIn.body().token()).getId();

        CountDownLatch renewed = new CountDownLatch(1);
        CountDownLatch go = new CountDownLatch(1);
        Future<RefreshTokenService.Rotation> refresh = pool.submit(() -> tx.execute(status -> {
            // The refresh has done its work but not committed yet...
            RefreshTokenService.Rotation rotation = refreshTokens.rotate(signIn.refreshToken());
            renewed.countDown();
            await(go);
            return rotation;
        }));
        assertThat(renewed.await(30, TimeUnit.SECONDS)).isTrue();
        // ...while the password is reset and every session of the account is ended
        Future<Integer> revoke = pool.submit(() -> sessionService.endAll(userId, "PASSWORD_RESET"));
        try {
            revoke.get(500, TimeUnit.MILLISECONDS);
        } catch (TimeoutException waitingForTheRefreshToCommit) {
            // The refresh holds the session row; the revocation goes through once it commits
        }
        go.countDown();
        RefreshTokenService.Rotation rotation = refresh.get(30, TimeUnit.SECONDS);
        revoke.get(30, TimeUnit.SECONDS);

        UserSession session = sessions.findById(sessionId).orElseThrow();
        assertThat(session.getRevokedAt()).as("the revocation must survive the refresh").isNotNull();
        assertThat(session.getRevokedReason()).isEqualTo("PASSWORD_RESET");
        assertThat(sessionService.isActive(sessionId, userId)).isFalse();
        if (rotation instanceof RefreshTokenService.Rotated rotated) {
            assertThat(refreshTokens.rotate(rotated.token())).isInstanceOf(RefreshTokenService.Invalid.class);
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(30, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Timed out");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
