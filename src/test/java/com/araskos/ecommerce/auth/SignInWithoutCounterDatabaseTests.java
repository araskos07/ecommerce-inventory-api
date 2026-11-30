package com.araskos.ecommerce.auth;

import com.araskos.ecommerce.auth.dto.LoginRequest;
import com.araskos.ecommerce.session.ClientInfo;
import com.araskos.ecommerce.throttle.DatabaseCounterStore;
import com.araskos.ecommerce.user.Role;
import com.araskos.ecommerce.user.UserService;
import com.araskos.ecommerce.user.dto.CreateUserRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;

/** A sign-in that has committed its session still answers with a token when the counters cannot be cleared. */
@SpringBootTest
class SignInWithoutCounterDatabaseTests {

    @MockitoSpyBean
    private DatabaseCounterStore counters;

    @Autowired
    private AuthService authService;

    @Autowired
    private UserService userService;

    @Test
    void noConnectionForClearingTheFailuresStillSignsIn() {
        String email = "cleared-" + UUID.randomUUID().toString().substring(0, 8) + "@test.local";
        userService.create(new CreateUserRequest("Cleared", "Later", email, null, "Secret123x", Role.SALES));
        doThrow(new CannotCreateTransactionException("Could not open a connection")).when(counters).remove(anyString());

        assertThat(authService.login(new LoginRequest(email, "Secret123x"), new ClientInfo("10.94.0.1", "test")).body().token())
                .isNotBlank();
    }
}
