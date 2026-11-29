package com.araskos.ecommerce.auth;

import com.araskos.ecommerce.auth.dto.AuthResponse;
import com.araskos.ecommerce.auth.dto.LoginRequest;
import com.araskos.ecommerce.security.CurrentUser;
import com.araskos.ecommerce.user.Permission;
import com.araskos.ecommerce.user.User;
import com.araskos.ecommerce.user.UserService;
import com.araskos.ecommerce.user.dto.UserResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.util.Set;

@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;
    private final UserService userService;

    @PostMapping("/login")
    public AuthResponse login(@Valid @RequestBody LoginRequest request) {
        return authService.login(request);
    }

    /** The signed-in staff member and what they are allowed to do (the UI hides what they cannot use). */
    @GetMapping("/me")
    @Transactional(readOnly = true)
    public Me me(@AuthenticationPrincipal Jwt jwt) {
        User user = userService.findActive(CurrentUser.id(jwt));
        return new Me(UserResponse.from(user), user.getRole().permissions());
    }

    public record Me(UserResponse user, Set<Permission> permissions) {
    }
}
