package com.araskos.ecommerce.auth.twofactor;

import com.araskos.ecommerce.common.BusinessException;
import com.araskos.ecommerce.user.Role;
import com.araskos.ecommerce.user.User;
import com.araskos.ecommerce.user.UserRepository;
import com.araskos.ecommerce.user.UserService;
import com.araskos.ecommerce.user.dto.CreateUserRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.io.ByteArrayOutputStream;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

/**
 * Two first-time setups of one account. The slower one has found no authenticator row and stops right there, while
 * the other creates and confirms one; then the slower one continues. It must not overwrite the confirmed row.
 */
@SpringBootTest
class TwoFactorCreateRaceTests {

    @MockitoSpyBean private TwoFactorSecretRepository secrets;
    @Autowired private TwoFactorService twoFactor;
    @Autowired private UserService userService;
    @Autowired private UserRepository users;
    @Autowired private SecretCipher cipher;

    private final ExecutorService pool = Executors.newCachedThreadPool();

    @AfterEach
    void tearDown() {
        pool.shutdownNow();
    }

    @Test
    void aSetupThatFoundNoRowCannotOverwriteOneCreatedAndConfirmedMeanwhile() throws Exception {
        long id = userService.create(new CreateUserRequest("First", "Setup", "first-setup-" + UUID.randomUUID() + "@shop.test",
                null, "Secret123!", Role.MANAGER)).id();
        User user = users.findById(id).orElseThrow();
        CountDownLatch checked = new CountDownLatch(1);
        CountDownLatch go = new CountDownLatch(1);
        Thread[] slow = new Thread[1];
        // The spy wraps a repository proxy and delegates to it through its default answer
        var real = org.mockito.Mockito.mockingDetails(secrets).getMockCreationSettings().getDefaultAnswer();
        doAnswer(invocation -> {
            Object exists = real.answer(invocation);
            if (Thread.currentThread() == slow[0]) {
                checked.countDown();
                await(go);
            }
            return exists;
        }).when(secrets).existsById(any());

        Future<TwoFactorService.Setup> late = pool.submit(() -> {
            slow[0] = Thread.currentThread();
            return twoFactor.begin(user);
        });
        if (!checked.await(30, TimeUnit.SECONDS)) {
            late.get(1, TimeUnit.SECONDS); // surfaces why the setup never reached the check
        }
        // Meanwhile another setup creates the row and the person confirms it
        byte[] confirmed = base32(twoFactor.begin(user).secret());
        assertThat(twoFactor.confirm(user, Totp.code(confirmed, Totp.step(Instant.now())))).hasSize(10);
        go.countDown();

        assertThatThrownBy(() -> late.get(30, TimeUnit.SECONDS)).isInstanceOf(ExecutionException.class)
                .hasCauseInstanceOf(BusinessException.class);
        TwoFactorSecret row = secrets.findById(id).orElseThrow();
        assertThat(row.isEnabled()).as("the confirmed authenticator stays on").isTrue();
        assertThat(cipher.decrypt(row.getSecretCipher(), id)).isEqualTo(confirmed);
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

    private static byte[] base32(String text) {
        String alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int buffer = 0;
        int bits = 0;
        for (char c : text.toCharArray()) {
            buffer = (buffer << 5) | alphabet.indexOf(c);
            bits += 5;
            if (bits >= 8) {
                out.write((buffer >> (bits - 8)) & 0xff);
                bits -= 8;
            }
        }
        return out.toByteArray();
    }
}
