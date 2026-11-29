package com.araskos.ecommerce.security;

import com.araskos.ecommerce.user.Permission;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;

/** Who is performing the current request. Code running without a request (startup jobs) acts as "System". */
public final class Actor {

    private Actor() {
    }

    public static boolean isSystem() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth == null || !(auth.getPrincipal() instanceof Jwt);
    }

    /** True for the system and for users whose role grants the permission. */
    public static boolean can(Permission permission) {
        if (isSystem()) {
            return true;
        }
        return SecurityContextHolder.getContext().getAuthentication().getAuthorities().stream()
                .anyMatch(a -> a.getAuthority().equals(permission.name()));
    }

    public static Long id() {
        return isSystem() ? null : Long.valueOf(jwt().getSubject());
    }

    public static String name() {
        return isSystem() ? "System" : String.valueOf(jwt().getClaims().getOrDefault("name", "Unknown"));
    }

    private static Jwt jwt() {
        return (Jwt) SecurityContextHolder.getContext().getAuthentication().getPrincipal();
    }
}
