package com.araskos.ecommerce.security;

import org.springframework.security.oauth2.jwt.Jwt;

/** Small helper to read the signed-in user's id from the token. */
public final class CurrentUser {

    private CurrentUser() {
    }

    public static Long id(Jwt jwt) {
        return Long.valueOf(jwt.getSubject());
    }
}
