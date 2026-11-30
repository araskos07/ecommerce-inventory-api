package com.araskos.ecommerce.config;

import com.araskos.ecommerce.common.BusinessException;
import com.araskos.ecommerce.user.User;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Set;

/**
 * Keeps a public demo usable for the next visitor: with DEMO_MODE=true the four demo accounts
 * cannot get a new password, a new role or be deactivated. Everything else works normally.
 */
@Component
public class DemoGuard {

    static final Set<String> DEMO_ACCOUNTS = Set.of(
            "admin@ecommerce.local", "manager@ecommerce.local", "warehouse@ecommerce.local", "sales@ecommerce.local");

    private final boolean enabled;

    public DemoGuard(@Value("${app.demo-mode:false}") boolean enabled) {
        this.enabled = enabled;
    }

    /** True for the four published demo accounts while DEMO_MODE is on. */
    public boolean isDemoAccount(User user) {
        return enabled && user.getEmail() != null && DEMO_ACCOUNTS.contains(user.getEmail().toLowerCase(java.util.Locale.ROOT));
    }

    public void protect(User user) {
        if (isDemoAccount(user)) {
            throw new BusinessException("This is a public demo: the demo accounts cannot be changed. Add a new team member to try it.");
        }
    }
}
