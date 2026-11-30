package com.araskos.ecommerce.security;

import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;

/**
 * The key that signs access tokens. Outside the public demo the application refuses to start without
 * JWT_SECRET: a key made up at startup would sign everybody out on every restart and differ between
 * instances, which is a configuration mistake rather than a setting.
 */
@Configuration
@EnableConfigurationProperties(JwtProperties.class)
public class JwtKeyConfig {

    static final int MIN_BYTES = 32;
    private static final SecureRandom RANDOM = new SecureRandom();

    @Bean
    public SecretKey jwtSigningKey(JwtProperties properties, @Value("${app.demo-mode:false}") boolean demoMode) {
        return signingKey(properties.secret(), demoMode);
    }

    static SecretKey signingKey(String secret, boolean demoMode) {
        byte[] bytes;
        if (secret == null || secret.isBlank()) {
            if (!demoMode) {
                throw new IllegalStateException("JWT_SECRET is not set. Set JWT_SECRET to a random value of at least "
                        + MIN_BYTES + " characters (only a public demo with DEMO_MODE=true may start without it)");
            }
            bytes = new byte[48];
            RANDOM.nextBytes(bytes);
            LoggerFactory.getLogger(JwtKeyConfig.class)
                    .warn("JWT_SECRET is not set: the demo uses a random key, so everyone is signed out on restart");
        } else {
            bytes = secret.getBytes(StandardCharsets.UTF_8);
            if (bytes.length < MIN_BYTES) {
                throw new IllegalStateException("JWT_SECRET must be at least " + MIN_BYTES + " characters long");
            }
        }
        return new SecretKeySpec(bytes, "HmacSHA256");
    }
}
