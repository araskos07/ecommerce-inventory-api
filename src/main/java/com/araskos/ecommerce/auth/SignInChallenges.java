package com.araskos.ecommerce.auth;

import com.araskos.ecommerce.auth.dto.AuthResponse;
import com.araskos.ecommerce.common.AuthenticationFailedException;
import com.araskos.ecommerce.security.JwtService;
import com.araskos.ecommerce.user.User;
import lombok.RequiredArgsConstructor;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/**
 * The short-lived proof that the password step succeeded, handed to the browser for the second step. It is a
 * signed token with "use": "2fa", so it can never pass as an access token, and it names the account version
 * it was issued for: a password change or reset in the meantime makes it worthless.
 */
@Component
@RequiredArgsConstructor
public class SignInChallenges {

    static final Duration LIFETIME = Duration.ofMinutes(5);
    static final String USE = "2fa";
    public static final String CODE = "CODE";
    public static final String ENROL = "ENROL";

    private final JwtService jwtService;
    private final JwtDecoder jwtDecoder;

    /** {@code pending} names the authenticator setup an enrolment challenge was bound to, or is null. */
    public record Challenge(long userId, String kind, long version, String pending) {
    }

    public AuthResponse issue(User user, String kind) {
        Instant expiresAt = Instant.now().plus(LIFETIME);
        return AuthResponse.secondStep(kind, token(user, kind, null, expiresAt), expiresAt);
    }

    /** An enrolment challenge that only completes with the setup whose pending secret has this fingerprint. */
    public String issueBound(User user, String pendingFingerprint) {
        return token(user, ENROL, pendingFingerprint, Instant.now().plus(LIFETIME));
    }

    private String token(User user, String kind, String pending, Instant expiresAt) {
        JwtClaimsSet.Builder claims = JwtClaimsSet.builder()
                .id(UUID.randomUUID().toString())
                .subject(String.valueOf(user.getId()))
                .issuedAt(Instant.now())
                .expiresAt(expiresAt)
                .claim(JwtService.USE, USE)
                .claim("kind", kind)
                .claim("ver", user.getVersion());
        if (pending != null) {
            claims.claim("pending", pending);
        }
        return jwtService.encode(claims.build());
    }

    public Challenge read(String token) {
        try {
            Jwt jwt = jwtDecoder.decode(token);
            Object version = jwt.getClaims().get("ver");
            if (!USE.equals(jwt.getClaimAsString(JwtService.USE)) || !(version instanceof Number number)) {
                throw expired();
            }
            return new Challenge(Long.parseLong(jwt.getSubject()), jwt.getClaimAsString("kind"), number.longValue(),
                    jwt.getClaimAsString("pending"));
        } catch (JwtException | IllegalArgumentException e) {
            throw expired();
        }
    }

    private static AuthenticationFailedException expired() {
        return new AuthenticationFailedException("This sign-in has expired. Please sign in again.");
    }
}
