package com.araskos.ecommerce.assistant.tool;

import com.araskos.ecommerce.user.Permission;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The signed-in person a question is answered for, captured once when the request arrives: their user id and
 * the authorities their role had at that moment. Every tool permission is checked against this captured
 * identity, never against "whoever is on the current thread", so a tool that somehow runs without the
 * caller's security context is refused instead of being treated as the system.
 */
public record Caller(long userId, Set<String> authorities) {

    public Caller {
        authorities = Set.copyOf(authorities);
    }

    public boolean can(Permission permission) {
        return permission != null && authorities.contains(permission.name());
    }

    /** The caller behind a request authenticated with a token; empty for anything else. */
    public static Optional<Caller> from(Authentication auth) {
        if (auth == null || !auth.isAuthenticated() || !(auth.getPrincipal() instanceof Jwt jwt) || jwt.getSubject() == null) {
            return Optional.empty();
        }
        long id;
        try {
            id = Long.parseLong(jwt.getSubject());
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
        return Optional.of(new Caller(id, auth.getAuthorities().stream().map(GrantedAuthority::getAuthority)
                .collect(Collectors.toSet())));
    }

    /** True when the given authentication is this same person (the thread carries the caller's context). */
    public boolean matches(Authentication auth) {
        return from(auth).map(other -> other.userId() == userId).orElse(false);
    }
}
