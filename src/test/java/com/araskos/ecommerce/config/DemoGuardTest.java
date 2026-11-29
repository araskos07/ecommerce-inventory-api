package com.araskos.ecommerce.config;

import com.araskos.ecommerce.common.BusinessException;
import com.araskos.ecommerce.user.User;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DemoGuardTest {

    private static User withEmail(String email) {
        User user = new User();
        user.setEmail(email);
        return user;
    }

    @Test
    void inDemoModeTheDemoAccountsCannotBeChanged() {
        DemoGuard guard = new DemoGuard(true);
        assertThatThrownBy(() -> guard.protect(withEmail("Admin@ecommerce.local"))).isInstanceOf(BusinessException.class);
        assertThatCode(() -> guard.protect(withEmail("new.person@shop.local"))).doesNotThrowAnyException();
    }

    @Test
    void outsideDemoModeNothingIsBlocked() {
        assertThatCode(() -> new DemoGuard(false).protect(withEmail("admin@ecommerce.local"))).doesNotThrowAnyException();
    }
}
