package com.araskos.ecommerce.auth;

import com.araskos.ecommerce.auth.dto.AuthResponse;
import com.araskos.ecommerce.auth.dto.LoginRequest;
import com.araskos.ecommerce.auth.dto.RegisterRequest;
import com.araskos.ecommerce.security.CurrentUser;
import com.araskos.ecommerce.user.UserService;
import com.araskos.ecommerce.user.dto.UserResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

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

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    public AuthResponse register(@Valid @RequestBody RegisterRequest request) {
        return authService.register(request);
    }

    @GetMapping("/me")
    public UserResponse me(@AuthenticationPrincipal Jwt jwt) {
        return userService.getById(CurrentUser.id(jwt));
    }
}
