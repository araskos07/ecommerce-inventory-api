package com.araskos.ecommerce.security;

import com.araskos.ecommerce.user.User;
import lombok.RequiredArgsConstructor;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

/**
 * Issues the short-lived access tokens. The token id ("jti") is the session id, and the "use" claim marks it
 * as an access token, so no other token this application signs can stand in for one.
 */
@Service
@RequiredArgsConstructor
public class JwtService {

    public static final String USE = "use";
    public static final String ACCESS = "access";

    private final JwtEncoder jwtEncoder;
    private final JwtProperties properties;

    /**
     * An access token for the session, valid for app.jwt.expiration-minutes but never beyond the session's own end.
     */
    public IssuedToken issue(User user, String sessionId, Instant sessionExpiresAt) {
        Instant now = Instant.now();
        Instant expiresAt = now.plus(properties.expirationMinutes(), ChronoUnit.MINUTES);
        if (sessionExpiresAt != null && sessionExpiresAt.isBefore(expiresAt)) {
            expiresAt = sessionExpiresAt;
        }
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .id(sessionId)
                .issuer(properties.issuer())
                .subject(String.valueOf(user.getId()))
                .issuedAt(now)
                .expiresAt(expiresAt)
                .claim(USE, ACCESS)
                .claim("email", user.getEmail())
                .claim("name", user.getFullName())
                .claim("roles", List.of(user.getRole().name()))
                .build();
        return new IssuedToken(encode(claims), expiresAt);
    }

    public String encode(JwtClaimsSet claims) {
        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
        return jwtEncoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
    }

    public record IssuedToken(String value, Instant expiresAt) {
    }
}
