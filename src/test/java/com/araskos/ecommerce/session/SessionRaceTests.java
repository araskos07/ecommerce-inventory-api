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
    // A spy that behaves like the real repository; one test uses it to stop a refresh at a chosen point
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean private UserSessionRepository sessions;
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

    @Test
    void twoTabsRefreshingWithTheSameCookieAtOnceKeepTheSessionOpen() throws Exception {
        String email = "tabs-" + UUID.randomUUID() + "@shop.test";
        long userId = userService.create(new CreateUserRequest("Two", "Tabs", email, null, "Secret123!", Role.SALES)).id();
        SignIn signIn = authService.login(new LoginRequest(email, "Secret123!"), new ClientInfo("10.91.0.2", "test"));
        String sessionId = jwtDecoder.decode(signIn.body().token()).getId();

        CountDownLatch renewed = new CountDownLatch(1);
        CountDownLatch go = new CountDownLatch(1);
        // The first tab's refresh has used the token and made the next one, but not committed yet...
        Future<RefreshTokenService.Rotation> first = pool.submit(() -> tx.execute(status -> {
            RefreshTokenService.Rotation rotation = refreshTokens.rotate(signIn.refreshToken());
            renewed.countDown();
            await(go);
            return rotation;
        }));
        assertThat(renewed.await(30, TimeUnit.SECONDS)).isTrue();
        // ...when the second tab, without a lock between tabs, presents the same cookie
        Future<RefreshTokenService.Rotation> second = pool.submit(() -> refreshTokens.rotate(signIn.refreshToken()));
        try {
            second.get(500, TimeUnit.MILLISECONDS);
        } catch (TimeoutException waitingForTheFirstTab) {
            // The second refresh waits for the first one's row lock
        }
        go.countDown();
        assertThat(first.get(30, TimeUnit.SECONDS)).isInstanceOf(RefreshTokenService.Rotated.class);
        // The just-replaced token is accepted once: an access token, no new refresh token, no reuse alarm
        assertThat(second.get(30, TimeUnit.SECONDS)).isInstanceOf(RefreshTokenService.Grace.class);
        assertThat(sessionService.isActive(sessionId, userId)).isTrue();
        // A third presentation is a copy
        assertThat(refreshTokens.rotate(signIn.refreshToken())).isInstanceOf(RefreshTokenService.Reused.class);
        assertThat(sessionService.isActive(sessionId, userId)).isFalse();
    }

    @Test
    void aGraceAttemptFailsWhenTheReplacingTokenIsUsedWhileItRuns() throws Exception {
        String email = "grace-" + UUID.randomUUID() + "@shop.test";
        long userId = userService.create(new CreateUserRequest("Grace", "Race", email, null, "Secret123!", Role.SALES)).id();
        SignIn signIn = authService.login(new LoginRequest(email, "Secret123!"), new ClientInfo("10.91.0.3", "test"));
        String sessionId = jwtDecoder.decode(signIn.body().token()).getId();
        String replaced = signIn.refreshToken();
        String successor = ((RefreshTokenService.Rotated) refreshTokens.rotate(replaced)).token();

        // A late tab presents the replaced token; its grace attempt stops just before it renews the session...
        CountDownLatch paused = new CountDownLatch(1);
        CountDownLatch go = new CountDownLatch(1);
        Thread[] late = new Thread[1];
        var real = org.mockito.Mockito.mockingDetails(sessions).getMockCreationSettings().getDefaultAnswer();
        org.mockito.Mockito.doAnswer(invocation -> {
            if (Thread.currentThread() == late[0]) {
                paused.countDown();
                await(go);
            }
            return real.answer(invocation);
        }).when(sessions).touchIfOpen(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
        Future<RefreshTokenService.Rotation> grace = pool.submit(() -> {
            late[0] = Thread.currentThread();
            return refreshTokens.rotate(replaced);
        });
        assertThat(paused.await(30, TimeUnit.SECONDS)).isTrue();
        // ...while the browser renews the session with the token that replaced it
        Future<RefreshTokenService.Rotation> renewal = pool.submit(() -> refreshTokens.rotate(successor));
        boolean renewedDuringGrace;
        try {
            renewal.get(500, TimeUnit.MILLISECONDS);
            renewedDuringGrace = true;
        } catch (TimeoutException heldBackByTheGraceAttempt) {
            renewedDuringGrace = false;
        }
        go.countDown();
        RefreshTokenService.Rotation lateResult = grace.get(30, TimeUnit.SECONDS);
        RefreshTokenService.Rotation renewed = renewal.get(30, TimeUnit.SECONDS);
        org.mockito.Mockito.reset(sessions);

        if (renewedDuringGrace) {
            // The replacing token was used while the grace attempt ran: the grace must fail and count as reuse
            assertThat(lateResult).as("grace after the successor was used").isInstanceOf(RefreshTokenService.Reused.class);
            assertThat(sessionService.isActive(sessionId, userId)).isFalse();
        } else {
            // The grace attempt held the replacing token until it finished; the renewal then went ahead
            assertThat(lateResult).isInstanceOf(RefreshTokenService.Grace.class);
            assertThat(renewed).isInstanceOf(RefreshTokenService.Rotated.class);
            assertThat(sessionService.isActive(sessionId, userId)).isTrue();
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
