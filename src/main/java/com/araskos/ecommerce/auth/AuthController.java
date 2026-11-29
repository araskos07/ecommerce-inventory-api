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

    /** Any staff member can change their own password; the current one is required. */
    @PostMapping("/password")
    @org.springframework.web.bind.annotation.ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
    public void changePassword(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody PasswordChange request) {
        authService.changePassword(CurrentUser.id(jwt), request.currentPassword(), request.newPassword());
    }

    public record PasswordChange(
            @jakarta.validation.constraints.NotBlank(message = "Enter your current password") String currentPassword,
            @jakarta.validation.constraints.NotBlank
            @jakarta.validation.constraints.Size(min = 8, max = 72, message = "Password must be 8-72 characters") String newPassword) {
    }

    public record Me(UserResponse user, Set<Permission> permissions) {
    }
}
