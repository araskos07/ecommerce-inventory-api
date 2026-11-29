package com.araskos.ecommerce.auth;

import com.araskos.ecommerce.auth.dto.AuthResponse;
import com.araskos.ecommerce.auth.dto.LoginRequest;
import com.araskos.ecommerce.auth.dto.RegisterRequest;
import com.araskos.ecommerce.common.AuthenticationFailedException;
import com.araskos.ecommerce.security.JwtService;
import com.araskos.ecommerce.user.Role;
import com.araskos.ecommerce.user.User;
import com.araskos.ecommerce.user.UserRepository;
import com.araskos.ecommerce.user.UserService;
import com.araskos.ecommerce.user.dto.CreateUserRequest;
import com.araskos.ecommerce.user.dto.UserResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class AuthService {

    private final UserRepository userRepository;
    private final UserService userService;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;

    @Transactional(readOnly = true)
    public AuthResponse login(LoginRequest request) {
        User user = userRepository.findByEmailIgnoreCaseAndDeletedAtIsNull(request.email().trim())
                .filter(u -> passwordEncoder.matches(request.password(), u.getPasswordHash()))
                // Same message for "unknown email" and "wrong password", so accounts cannot be guessed
                .orElseThrow(() -> new AuthenticationFailedException("Invalid email or password"));
        return toResponse(user);
    }

    /** Public sign-up always creates a CUSTOMER; only admins can create other admins. */
    @Transactional
    public AuthResponse register(RegisterRequest request) {
        UserResponse created = userService.create(new CreateUserRequest(request.firstName(), request.lastName(),
                request.email(), request.phone(), request.password(), Role.CUSTOMER));
        return toResponse(userService.findActive(created.id()));
    }

    private AuthResponse toResponse(User user) {
        JwtService.IssuedToken token = jwtService.issue(user);
        return new AuthResponse(token.value(), token.expiresAt(), UserResponse.from(user));
    }
}
