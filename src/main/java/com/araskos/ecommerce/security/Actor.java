package com.araskos.ecommerce.security;

import com.araskos.ecommerce.user.Permission;
import org.springframework.security.core.Authentication;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import java.util.List;
import java.util.function.Supplier;

/** Who is performing the current request or explicitly scoped system work. */
public final class Actor {

    private Actor() {
    }

    public static boolean isSystem() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth instanceof SystemAuthentication;
    }

    /** True for the system and for users whose role grants the permission. */
    public static boolean can(Permission permission) {
        if (isSystem()) {
            return true;
        }
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return jwt() != null && auth.getAuthorities().stream()
                .anyMatch(a -> a.getAuthority().equals(permission.name()));
    }

    public static Long id() {
        Jwt jwt = jwt();
        return jwt == null ? null : Long.valueOf(jwt.getSubject());
    }

    public static String name() {
        Jwt jwt = jwt();
        return isSystem() ? "System" : jwt == null ? "Unknown"
                : String.valueOf(jwt.getClaims().getOrDefault("name", "Unknown"));
    }

    private static Jwt jwt() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.isAuthenticated() && auth.getPrincipal() instanceof Jwt jwt ? jwt : null;
    }

    public static void runAsSystem(Runnable work) {
        runAsSystem(() -> { work.run(); return null; });
    }

    public static <T> T runAsSystem(Supplier<T> work) {
        var previous = SecurityContextHolder.getContext();
        var system = SecurityContextHolder.createEmptyContext();
        system.setAuthentication(new SystemAuthentication());
        SecurityContextHolder.setContext(system);
        try {
            return work.get();
        } finally {
            SecurityContextHolder.setContext(previous);
        }
    }

    private static final class SystemAuthentication extends AbstractAuthenticationToken {
        private SystemAuthentication() {
            super(List.of());
            setAuthenticated(true);
        }

        @Override public Object getCredentials() { return ""; }
        @Override public Object getPrincipal() { return "System"; }
    }
}
