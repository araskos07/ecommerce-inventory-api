package com.araskos.ecommerce.auth.dto;

import com.araskos.ecommerce.user.Permission;
import com.araskos.ecommerce.user.dto.UserResponse;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.List;
import java.util.Set;

/**
 * The answer to a sign-in step or a refresh. Either the person is signed in ({@code token} is the short-lived
 * access token and the refresh token is set as a cookie), or the password was right and a second step is due:
 * {@code twoFactor} is {@code CODE} (enter the authenticator code) or {@code ENROL} (set up an authenticator
 * first) and {@code challenge} carries the sign-in to that step. {@code recoveryCodes} appears once, when a
 * sign-in completes an enrolment.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record AuthResponse(String token, Instant expiresAt, UserResponse user, Set<Permission> permissions,
                           Boolean apiDocs, String twoFactor, String challenge, Instant challengeExpiresAt,
                           List<String> recoveryCodes) {

    public static AuthResponse signedIn(String token, Instant expiresAt, UserResponse user, Set<Permission> permissions,
                                        boolean apiDocs) {
        return new AuthResponse(token, expiresAt, user, permissions, apiDocs, null, null, null, null);
    }

    public static AuthResponse secondStep(String kind, String challenge, Instant challengeExpiresAt) {
        return new AuthResponse(null, null, null, null, null, kind, challenge, challengeExpiresAt, null);
    }

    public AuthResponse withRecoveryCodes(List<String> codes) {
        return new AuthResponse(token, expiresAt, user, permissions, apiDocs, twoFactor, challenge, challengeExpiresAt, codes);
    }
}
