package com.araskos.ecommerce.auth.twofactor;

import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;

/**
 * The key for the stored authenticator secrets, from TOTP_ENCRYPTION_KEY. It fails closed: outside the public
 * demo the application does not start without it, because owners must use two-step sign-in and their secrets
 * must not be stored readable. Any value of 32 or more characters works; the AES-256 key is its SHA-256 digest.
 */
@Configuration
@EnableConfigurationProperties(TwoFactorProperties.class)
public class TwoFactorKeyConfig {

    static final int MIN_LENGTH = 32;
    private static final SecureRandom RANDOM = new SecureRandom();

    @Bean
    public SecretCipher totpSecretCipher(TwoFactorProperties properties, @Value("${app.demo-mode:false}") boolean demoMode) {
        return new SecretCipher(new SecretKeySpec(keyBytes(properties.encryptionKey(), demoMode), "AES"));
    }

    static byte[] keyBytes(String material, boolean demoMode) {
        if (material == null || material.isBlank()) {
            if (!demoMode) {
                throw new IllegalStateException("TOTP_ENCRYPTION_KEY is not set. Set it to a random value of at least "
                        + MIN_LENGTH + " characters (only a public demo with DEMO_MODE=true may start without it)");
            }
            LoggerFactory.getLogger(TwoFactorKeyConfig.class).warn("TOTP_ENCRYPTION_KEY is not set: the demo uses a "
                    + "random key, so authenticators set up in it stop working after a restart (recovery codes still work)");
            byte[] random = new byte[32];
            RANDOM.nextBytes(random);
            return random;
        }
        if (material.length() < MIN_LENGTH) {
            throw new IllegalStateException("TOTP_ENCRYPTION_KEY must be at least " + MIN_LENGTH + " characters long");
        }
        try {
            return MessageDigest.getInstance("SHA-256").digest(material.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
