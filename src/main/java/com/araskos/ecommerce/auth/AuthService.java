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
    private final com.araskos.ecommerce.session.RefreshTokenService refreshTokens;
    private final com.araskos.ecommerce.session.SessionProperties sessionProperties;
    private final TransactionTemplate transactions;
    private final com.araskos.ecommerce.auth.twofactor.TwoFactorService twoFactor;
    private final com.araskos.ecommerce.auth.twofactor.TwoFactorThrottle twoFactorThrottle;
    private final SignInChallenges challenges;

    @org.springframework.beans.factory.annotation.Value("${springdoc.api-docs.enabled:true}")
    private boolean apiDocs;

    /**
     * Only staff can sign in; customer records have no login. Every attempt is recorded with its
     * address and device, and a successful one opens a session that can be ended later.
     * <p>
     * The attempt is counted against the lock first, in its own short transaction, so the count is
     * shared with every other instance at once and stays even if this sign-in fails later. A refused
     * sign-in still commits, so the failed attempt stays recorded (nothing else is written then).
     */
    public SignIn login(LoginRequest request, ClientInfo client) {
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
        if (outcome instanceof SignIn response) {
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
        // The password is right. With an authenticator the sign-in needs its code next; an owner without one
        // has to set one up first. Either way no session exists until the second step succeeds.
        if (twoFactor.enabled(found.getId())) {
            return SignIn.pending(challenges.issue(found, SignInChallenges.CODE));
        }
        if (twoFactor.required(found)) {
            return SignIn.pending(challenges.issue(found, SignInChallenges.ENROL));
        }
        return startSession(found, email, client, false);
    }

    /**
     * The second sign-in step: the code from the authenticator app or a recovery code, or for an owner who had
     * none the first code of the authenticator just set up. Every attempt is counted first, like a password,
     * and a wrong code is recorded in the sign-in history.
     */
    public SignIn completeTwoFactor(String challengeToken, String code, String recoveryCode, ClientInfo client) {
        SignInChallenges.Challenge challenge = challenges.read(challengeToken);
        try {
            twoFactorThrottle.reserve(challenge.userId());
        } catch (TooManyAttemptsException locked) {
            transactions.executeWithoutResult(status -> userRepository.findById(challenge.userId()).ifPresent(user ->
                    sessionService.recordAttempt(user.getEmail(), user.getId(), SignInAttempt.Result.LOCKED, client)));
            throw locked;
        }
        Object outcome = transactions.execute(status -> secondStep(challenge, code, recoveryCode, client));
        if (outcome instanceof SignIn signIn) {
            try {
                twoFactorThrottle.succeeded(challenge.userId());
            } catch (org.springframework.dao.DataAccessException | org.springframework.transaction.TransactionException e) {
                log.warn("Could not clear the code failures after a successful sign-in: {}", LogSanitizer.sanitize(e.getMessage()));
            }
            return signIn;
        }
        if (outcome == SignInAttempt.Result.WRONG_CODE) {
            throw new AuthenticationFailedException("The code is not correct");
        }
        throw new AuthenticationFailedException("This sign-in has expired. Please sign in again.");
    }

    private Object secondStep(SignInChallenges.Challenge challenge, String code, String recoveryCode, ClientInfo client) {
        User user = userRepository.findByIdAndDeletedAtIsNull(challenge.userId()).filter(u -> u.getRole().isStaff())
                .filter(u -> u.getVersion() != null && u.getVersion() == challenge.version()).orElse(null);
        if (user == null) {
            return Boolean.FALSE;
        }
        java.util.List<String> newCodes = null;
        boolean accepted;
        if (SignInChallenges.ENROL.equals(challenge.kind())) {
            // Only the setup this challenge started can be confirmed with it
            if (challenge.pending() == null) {
                return Boolean.FALSE;
            }
            newCodes = twoFactor.confirm(user, code, challenge.pending());
            accepted = newCodes != null;
        } else if (recoveryCode != null && !recoveryCode.isBlank()) {
            accepted = twoFactor.checkRecoveryCode(user, recoveryCode);
        } else {
            accepted = twoFactor.checkCode(user, code);
        }
        if (!accepted) {
            sessionService.recordAttempt(user.getEmail(), user.getId(), SignInAttempt.Result.WRONG_CODE, client);
            return SignInAttempt.Result.WRONG_CODE;
        }
        SignIn signIn = startSession(user, user.getEmail(), client, true);
        return newCodes == null ? signIn
                : new SignIn(signIn.body().withRecoveryCodes(newCodes), signIn.refreshToken(), signIn.sessionExpiresAt());
    }

    /**
     * Starts the authenticator setup of an owner who must have one before the sign-in can complete. The answer
     * carries a new challenge bound to this setup: the sign-in completes only with a code of this secret, so a
     * second setup started with the same password step cannot be confirmed in its place.
     */
    public Enrolment beginEnrolment(String challengeToken) {
        SignInChallenges.Challenge challenge = challenges.read(challengeToken);
        if (!SignInChallenges.ENROL.equals(challenge.kind())) {
            throw new AuthenticationFailedException("This sign-in has expired. Please sign in again.");
        }
        return transactions.execute(status -> {
            User user = userRepository.findByIdAndDeletedAtIsNull(challenge.userId())
                    .filter(u -> u.getVersion() != null && u.getVersion() == challenge.version())
                    .orElseThrow(() -> new AuthenticationFailedException("This sign-in has expired. Please sign in again."));
            var pending = twoFactor.start(user);
            return new Enrolment(pending.setup().secret(), pending.setup().otpauthUri(), pending.setup().qrCode(),
                    challenges.issueBound(user, pending.fingerprint()));
        });
    }

    /** An authenticator setup during sign-in, with the challenge that completes it. */
    public record Enrolment(String secret, String otpauthUri, String qrCode, String challenge) {
    }

    /**
     * Opens a session for a person whose sign-in is complete: the session row, its first refresh token, the
     * sign-in record and an access token. Runs in the sign-in transaction.
     */
    SignIn startSession(User user, String email, ClientInfo client, boolean secondFactor) {
        // Only the sign-in time is written, and only if the account is unchanged since it was read and
        // checked above. Writing the whole entity here would put back an old password hash or role when
        // a reset or role change committed while this sign-in was running.
        LocalDateTime signedInAt = LocalDateTime.now();
        if (userRepository.recordLogin(user.getId(), user.getVersion(), signedInAt) == 0) {
            throw new org.springframework.orm.ObjectOptimisticLockingFailureException(User.class, user.getId());
        }
        java.time.Instant sessionEnd = java.time.Instant.now().plus(java.time.Duration.ofMinutes(sessionProperties.lifetimeMinutes()));
        UserSession session = sessionService.start(user, client, LocalDateTime.ofInstant(sessionEnd, java.time.ZoneId.systemDefault()),
                secondFactor);
        String refreshToken = refreshTokens.issue(session.getId());
        sessionService.recordAttempt(email, user.getId(), SignInAttempt.Result.SUCCESS, client);
        auditService.recordAs(user, "auth.login", "User", user.getId(), "Signed in");
        JwtService.IssuedToken token = jwtService.issue(user, session.getId(), sessionEnd);
        return new SignIn(AuthResponse.signedIn(token.value(), token.expiresAt(), UserResponse.from(user).withLastLoginAt(signedInAt),
                user.getRole().permissions(), apiDocs), refreshToken, sessionEnd);
    }

    /**
     * Renews a session with its refresh token: a new access token and the next refresh token, or null when the
     * token is unknown, already used (the session is then ended) or its session or account has ended. A token that
     * was replaced a moment ago by another tab gives an access token without a new refresh token.
     */
    public SignIn refresh(String refreshToken) {
        var rotation = refreshTokens.rotate(refreshToken);
        if (rotation instanceof com.araskos.ecommerce.session.RefreshTokenService.Rotated rotated) {
            return renewed(rotated.session(), rotated.user(), rotated.token());
        }
        if (rotation instanceof com.araskos.ecommerce.session.RefreshTokenService.Grace grace) {
            // A tab that refreshed at the same moment as another: the browser already has the newest cookie
            return renewed(grace.session(), grace.user(), null);
        }
        return null;
    }

    private SignIn renewed(UserSession session, User user, String nextRefreshToken) {
        if (!session.isSecondFactor() && twoFactor.required(user)) {
            // A password-only session of someone who now needs two-step sign-in (a promotion to owner): it ends here
            sessionService.endIfOpen(session.getId(), "TWO_FACTOR_REQUIRED");
            return null;
        }
        java.time.Instant sessionEnd = session.getExpiresAt().atZone(java.time.ZoneId.systemDefault()).toInstant();
        JwtService.IssuedToken token = jwtService.issue(user, session.getId(), sessionEnd);
        return new SignIn(AuthResponse.signedIn(token.value(), token.expiresAt(), UserResponse.from(user),
                user.getRole().permissions(), apiDocs), nextRefreshToken, sessionEnd);
    }

    /** Signing out with the refresh cookie ends its session, whether the token was the newest one or not. */
    public void signOut(String refreshToken) {
        refreshTokens.sessionOf(refreshToken).ifPresent(sessionService::signOut);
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
