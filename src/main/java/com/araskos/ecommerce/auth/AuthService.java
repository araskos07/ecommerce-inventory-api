package com.araskos.ecommerce.auth;

import com.araskos.ecommerce.audit.AuditService;
import com.araskos.ecommerce.auth.dto.AuthResponse;
import com.araskos.ecommerce.auth.dto.LoginRequest;
import com.araskos.ecommerce.common.AuthenticationFailedException;
import com.araskos.ecommerce.security.JwtService;
import com.araskos.ecommerce.user.User;
import com.araskos.ecommerce.user.UserRepository;
import com.araskos.ecommerce.user.dto.UserResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

@Service
@RequiredArgsConstructor
public class AuthService {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final AuditService auditService;
    private final LoginThrottle loginThrottle;
    private final com.araskos.ecommerce.config.DemoGuard demoGuard;

    /** Only staff can sign in. Customer records have no login. */
    @Transactional
    public AuthResponse login(LoginRequest request) {
        String email = request.email().trim();
        loginThrottle.check(email);
        User user = userRepository.findByEmailIgnoreCaseAndDeletedAtIsNull(email)
                .filter(u -> u.getRole().isStaff())
                .filter(u -> passwordEncoder.matches(request.password(), u.getPasswordHash()))
                // Same message for "unknown email" and "wrong password", so accounts cannot be guessed
                .orElseThrow(() -> {
                    loginThrottle.failed(email);
                    return new AuthenticationFailedException("Invalid email or password");
                });
        loginThrottle.succeeded(email);
        user.setLastLoginAt(LocalDateTime.now());
        auditService.recordAs(user, "auth.login", "User", user.getId(), "Signed in");
        JwtService.IssuedToken token = jwtService.issue(user);
        return new AuthResponse(token.value(), token.expiresAt(), UserResponse.from(user), user.getRole().permissions());
    }

    @Transactional
    public void changePassword(Long userId, String currentPassword, String newPassword) {
        User user = userRepository.findById(userId).filter(u -> !u.isDeleted())
                .orElseThrow(() -> new AuthenticationFailedException("Account not found"));
        demoGuard.protect(user);
        if (!passwordEncoder.matches(currentPassword, user.getPasswordHash())) {
            throw new IllegalArgumentException("Your current password is not correct");
        }
        if (passwordEncoder.matches(newPassword, user.getPasswordHash())) {
            throw new IllegalArgumentException("The new password must be different from the current one");
        }
        user.setPasswordHash(passwordEncoder.encode(newPassword));
        auditService.recordAs(user, "auth.password", "User", user.getId(), "Changed own password");
    }
}
