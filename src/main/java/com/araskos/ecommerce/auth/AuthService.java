package com.araskos.ecommerce.auth;

import com.araskos.ecommerce.audit.AuditService;
import com.araskos.ecommerce.auth.dto.AuthResponse;
import com.araskos.ecommerce.auth.dto.LoginRequest;
import com.araskos.ecommerce.common.AuthenticationFailedException;
import com.araskos.ecommerce.security.JwtService;
import com.araskos.ecommerce.session.ClientInfo;
import com.araskos.ecommerce.session.SessionService;
import com.araskos.ecommerce.session.SignInAttempt;
import com.araskos.ecommerce.session.UserSession;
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
    private final SessionService sessionService;

    /**
     * Only staff can sign in; customer records have no login. Every attempt is recorded with its
     * address and device, and a successful one opens a session that can be ended later.
     */
    // A refused sign-in still commits, so the failed attempt stays recorded (nothing else is written then)
    @Transactional(noRollbackFor = {AuthenticationFailedException.class, com.araskos.ecommerce.common.TooManyAttemptsException.class})
    public AuthResponse login(LoginRequest request, ClientInfo client) {
        String email = request.email().trim();
        User found = userRepository.findByEmailIgnoreCaseAndDeletedAtIsNull(email).orElse(null);
        Long knownId = found == null ? null : found.getId();
        try {
            loginThrottle.check(email, client.ip());
            loginThrottle.checkIp(client.ip());
        } catch (RuntimeException locked) {
            sessionService.recordAttempt(email, knownId, SignInAttempt.Result.LOCKED, client);
            throw locked;
        }
        if (found == null) {
            // Spend the same time as a real password check, so response times do not reveal unknown emails
            passwordEncoder.matches(request.password(), dummyHash());
        }
        SignInAttempt.Result failure = found == null ? SignInAttempt.Result.UNKNOWN_ACCOUNT
                : !found.getRole().isStaff() ? SignInAttempt.Result.NOT_STAFF
                : !passwordEncoder.matches(request.password(), found.getPasswordHash()) ? SignInAttempt.Result.WRONG_PASSWORD
                : null;
        if (failure != null) {
            loginThrottle.failed(email, client.ip());
            loginThrottle.failedFromIp(client.ip());
            sessionService.recordAttempt(email, knownId, failure, client);
            // Same message for every reason, so nobody can find out which emails have an account
            throw new AuthenticationFailedException("Invalid email or password");
        }
        User user = found;
        // Only the sign-in time is written, and only if the account is unchanged since it was read and
        // checked above. Writing the whole entity here would put back an old password hash or role when
        // a reset or role change committed while this sign-in was running.
        LocalDateTime signedInAt = LocalDateTime.now();
        if (userRepository.recordLogin(user.getId(), user.getVersion(), signedInAt) == 0) {
            throw new org.springframework.orm.ObjectOptimisticLockingFailureException(User.class, user.getId());
        }
        loginThrottle.succeeded(email, client.ip());
        java.time.Instant expiresAt = jwtService.expiryFromNow();
        UserSession session = sessionService.start(user, client,
                LocalDateTime.ofInstant(expiresAt, java.time.ZoneId.systemDefault()));
        sessionService.recordAttempt(email, user.getId(), SignInAttempt.Result.SUCCESS, client);
        auditService.recordAs(user, "auth.login", "User", user.getId(), "Signed in");
        JwtService.IssuedToken token = jwtService.issue(user, session.getId(), expiresAt);
        return new AuthResponse(token.value(), token.expiresAt(), UserResponse.from(user).withLastLoginAt(signedInAt),
                user.getRole().permissions());
    }

    private volatile String dummyHash;

    private String dummyHash() {
        if (dummyHash == null) {
            dummyHash = passwordEncoder.encode(java.util.UUID.randomUUID().toString());
        }
        return dummyHash;
    }

    /** Changes the password and signs out every other device; the current one stays signed in. */
    @Transactional
    public void changePassword(Long userId, String sessionId, String currentPassword, String newPassword) {
        User user = userRepository.findById(userId).filter(u -> !u.isDeleted())
                .orElseThrow(() -> new AuthenticationFailedException("Account not found"));
        demoGuard.protect(user);
        if (!passwordEncoder.matches(currentPassword, user.getPasswordHash())) {
            throw new IllegalArgumentException("Your current password is not correct");
        }
        if (passwordEncoder.matches(newPassword, user.getPasswordHash())) {
            throw new IllegalArgumentException("The new password must be different from the current one");
        }
        PasswordPolicy.check(newPassword, user.getEmail());
        // Write the account first and end the sessions after: a sign-in with the old password either
        // committed before (and its session is ended here) or fails on the changed account version
        user.setPasswordHash(passwordEncoder.encode(newPassword));
        userRepository.saveAndFlush(user);
        sessionService.endOthers(user.getId(), sessionId, "PASSWORD_CHANGED");
        auditService.recordAs(user, "auth.password", "User", user.getId(), "Changed own password");
    }
}
