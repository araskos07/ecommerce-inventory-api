package com.araskos.ecommerce.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * JWT settings from application.properties.
 * The secret must be at least 32 characters; set JWT_SECRET in production.
 */
@ConfigurationProperties(prefix = "app.jwt")
public record JwtProperties(String secret, long expirationMinutes, String issuer) {
}
