package com.araskos.ecommerce.auth;

import com.araskos.ecommerce.auth.dto.AuthResponse;

import java.time.Instant;

/**
 * A sign-in step or refresh as the controller needs it: the body for the browser and, when a session was
 * started or renewed, the refresh token for the cookie.
 */
public record SignIn(AuthResponse body, String refreshToken, Instant sessionExpiresAt) {

    static SignIn pending(AuthResponse body) {
        return new SignIn(body, null, null);
    }
}
