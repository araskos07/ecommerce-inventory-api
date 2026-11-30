package com.araskos.ecommerce.auth;

import com.araskos.ecommerce.audit.AuditService;
import com.araskos.ecommerce.auth.dto.AuthResponse;
import com.araskos.ecommerce.auth.dto.LoginRequest;
import com.araskos.ecommerce.common.AuthenticationFailedException;
import com.araskos.ecommerce.common.LogSanitizer;
import com.araskos.ecommerce.common.TooManyAttemptsException;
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
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;

@lombok.extern.slf4j.Slf4j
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
    private final TransactionTemplate transactions;

    /**
     * Only staff can sign in; customer records have no login. Every attempt is recorded with its
     * address and device, and a successful one opens a session that can be ended later.
     * <p>
     * The attempt is counted against the lock first, in its own short transaction, so the count is
     * shared with every other instance at once and stays even if this sign-in fails later. A refused
     * sign-in still commits, so the failed attempt stays recorded (nothing else is written then).
     */
    public AuthResponse login(LoginRequest request, ClientInfo client) {
        String email = request.email().trim();
        try {
            loginThrottle.reserve(email, client.ip());
        } catch (LoginThrottle.Locked locked) {
            transactions.executeWithoutResult(status -> sessionService.recordLocked(email,
                    userRepository.findByEmailIgnoreCaseAndDeletedAtIsNull(email).map(User::getId).orElse(null),
                    locked.window(), client));
            throw new TooManyAttemptsException(locked.getMessage());
        }
        Object outcome = transactions.execute(status -> signIn(email, request.password(), client));
        if (outcome instanceof AuthResponse response) {
            // Only once the sign-in has committed. Done outside the transaction, so a sign-in never holds
            // two database connections at once.
            try {
                loginThrottle.succeeded(email, client.ip());
            } catch (org.springframework.dao.DataAccessException | org.springframework.transaction.TransactionException e) {
                // The sign-in has committed; old failures then simply run out with their window
                log.warn("Could not clear the sign-in failures after a successful sign-in: {}", LogSanitizer.sanitize(e.getMessage()));
            }
            return response;
        }
        // Same message for every reason, so nobody can find out which emails have an account
        throw new AuthenticationFailedException("Invalid email or password");
    }

    /** The response, or the reason the sign-in failed, which is recorded and committed with the transaction. */
    private Object signIn(String email, String password, ClientInfo client) {
        User found = userRepository.findByEmailIgnoreCaseAndDeletedAtIsNull(email).orElse(null);
        Long knownId = found == null ? null : found.getId();
        if (found == null) {
            // Spend the same time as a real password check, so response times do not reveal unknown emails
            passwordEncoder.matches(password, dummyHash());
        }
        SignInAttempt.Result failure = found == null ? SignInAttempt.Result.UNKNOWN_ACCOUNT
                : !found.getRole().isStaff() ? SignInAttempt.Result.NOT_STAFF
                : !passwordEncoder.matches(password, found.getPasswordHash()) ? SignInAttempt.Result.WRONG_PASSWORD
                : null;
        if (failure != null) {
            // The attempt was already counted as a failure by reserve()
            sessionService.recordAttempt(email, knownId, failure, client);
            return failure;
        }
        User user = found;
        // Only the sign-in time is written, and only if the account is unchanged since it was read and
        // checked above. Writing the whole entity here would put back an old password hash or role when
        // a reset or role change committed while this sign-in was running.
        LocalDateTime signedInAt = LocalDateTime.now();
        if (userRepository.recordLogin(user.getId(), user.getVersion(), signedInAt) == 0) {
            throw new org.springframework.orm.ObjectOptimisticLockingFailureException(User.class, user.getId());
        }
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
