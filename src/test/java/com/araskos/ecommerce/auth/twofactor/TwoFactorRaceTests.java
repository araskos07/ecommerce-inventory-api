package com.araskos.ecommerce.auth.twofactor;

import com.araskos.ecommerce.common.BusinessException;
import com.araskos.ecommerce.user.Role;
import com.araskos.ecommerce.user.User;
import com.araskos.ecommerce.user.UserRepository;
import com.araskos.ecommerce.user.UserService;
import com.araskos.ecommerce.user.dto.CreateUserRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.ByteArrayOutputStream;
import java.time.Instant;
import java.util.List;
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
 * A new setup racing the confirmation of an earlier one. The setup reads the account's authenticator row before
 * the confirmation commits and continues afterwards, in the same transaction, on the copy it read.
 */
@SpringBootTest
class TwoFactorRaceTests {

    @Autowired private UserService userService;
    @Autowired private UserRepository users;
    @Autowired private TwoFactorService twoFactor;
    @Autowired private TwoFactorSecretRepository secrets;
    @Autowired private SecretCipher cipher;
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
    void aSetupThatReadTheRowBeforeAConfirmationCannotUndoIt() throws Exception {
        String email = "setup-race-" + UUID.randomUUID() + "@shop.test";
        long id = userService.create(new CreateUserRequest("Setup", "Race", email, null, "Secret123!", Role.MANAGER)).id();
        User user = users.findById(id).orElseThrow();
        byte[] first = base32(twoFactor.begin(user).secret());

        CountDownLatch read = new CountDownLatch(1);
        CountDownLatch go = new CountDownLatch(1);
        Future<TwoFactorService.Setup> late = pool.submit(() -> tx.execute(status -> {
            // The second setup has read the row while it was still a pending setup...
            secrets.findById(id).orElseThrow();
            read.countDown();
            await(go);
            return twoFactor.begin(user);
        }));
        assertThat(read.await(30, TimeUnit.SECONDS)).isTrue();
        // ...and the first setup is confirmed meanwhile
        List<String> codes = twoFactor.confirm(user, Totp.code(first, Totp.step(Instant.now())));
        assertThat(codes).hasSize(10);
        go.countDown();

        assertThatThrownBy(() -> late.get(30, TimeUnit.SECONDS)).isInstanceOf(ExecutionException.class)
                .hasCauseInstanceOf(BusinessException.class);
        TwoFactorSecret row = secrets.findById(id).orElseThrow();
        assertThat(row.isEnabled()).as("the confirmed authenticator stays on").isTrue();
        assertThat(cipher.decrypt(row.getSecretCipher(), id)).as("and keeps its secret").isEqualTo(first);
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
