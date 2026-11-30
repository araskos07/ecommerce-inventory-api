package com.araskos.ecommerce.session;

import com.araskos.ecommerce.common.ResourceNotFoundException;
import com.araskos.ecommerce.user.User;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Signed-in devices. Tokens stay stateless for speed, but each carries a session id that is checked
 * on every request, so ending a session takes effect at once instead of when the token expires.
 */
@Service
public class SessionService {

    private final UserSessionRepository sessions;
    private final SignInAttemptRepository attempts;
    private final com.araskos.ecommerce.audit.AuditService auditService;
    private final JdbcTemplate jdbc;
    private final String attemptsTable;
    private final com.araskos.ecommerce.user.UserRepository users;

    public SessionService(UserSessionRepository sessions, SignInAttemptRepository attempts,
                          com.araskos.ecommerce.audit.AuditService auditService, JdbcTemplate jdbc,
                          @Value("${spring.jpa.properties.hibernate.default_schema:}") String schema,
                          com.araskos.ecommerce.user.UserRepository users) {
        this.users = users;
        this.sessions = sessions;
        this.attempts = attempts;
        this.auditService = auditService;
        this.jdbc = jdbc;
        this.attemptsTable = schema == null || schema.isBlank() ? "sign_in_attempts" : schema.trim() + ".sign_in_attempts";
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public UserSession start(User user, ClientInfo client, LocalDateTime expiresAt, boolean secondFactor) {
        LocalDateTime now = LocalDateTime.now();
        UserSession session = new UserSession();
        session.setId(UUID.randomUUID().toString());
        session.setUserId(user.getId());
        session.setIpAddress(client.ip());
        session.setUserAgent(client.userAgent());
        session.setCreatedAt(now);
        session.setLastSeenAt(now);
        session.setExpiresAt(expiresAt);
        session.setSecondFactor(secondFactor);
        return sessions.save(session);
    }

    /** The session, if it is still open and belongs to this user. */
    @Transactional(readOnly = true)
    public java.util.Optional<UserSession> open(String sessionId, Long userId) {
        if (sessionId == null) {
            return java.util.Optional.empty();
        }
        LocalDateTime now = LocalDateTime.now();
        return sessions.findById(sessionId).filter(s -> s.getUserId().equals(userId) && s.isActive(now));
    }

    /** Ends the sessions of a person that were opened without a second factor; returns how many. */
    @Transactional
    public int endWithoutSecondFactor(Long userId, String reason) {
        return sessions.revokeWithoutSecondFactor(userId, LocalDateTime.now(), reason);
    }

    /** Ends one session unless it has already ended. */
    @Transactional
    public boolean endIfOpen(String sessionId, String reason) {
        return sessions.revokeIfOpen(sessionId, LocalDateTime.now(), reason) == 1;
    }

    /** Called for every authenticated request: is this session still open, and does it belong to this user? */
    @Transactional(readOnly = true)
    public boolean isActive(String sessionId, Long userId) {
        if (sessionId == null) {
            return false;
        }
        LocalDateTime now = LocalDateTime.now();
        return sessions.findById(sessionId)
                .filter(s -> s.getUserId().equals(userId) && s.isActive(now))
                .isPresent();
    }

    public void touch(String sessionId) {
        LocalDateTime now = LocalDateTime.now();
        sessions.touch(sessionId, now, now.minusMinutes(1));
    }

    @Transactional
    public void end(String sessionId, String reason) {
        UserSession session = sessions.findById(sessionId)
                .orElseThrow(() -> new ResourceNotFoundException("Session not found: " + sessionId));
        if (session.getRevokedAt() == null) {
            session.setRevokedAt(LocalDateTime.now());
            session.setRevokedReason(reason);
            if ("SIGNED_OUT".equals(reason)) {
                auditService.record("auth.logout", "User", session.getUserId(), "Signed out");
            }
        }
    }

    /** Signing out without an access token (with the refresh cookie): ends the session in the person's name. */
    @Transactional
    public void signOut(String sessionId) {
        sessions.findById(sessionId).filter(s -> s.getRevokedAt() == null).ifPresent(session -> {
            session.setRevokedAt(LocalDateTime.now());
            session.setRevokedReason("SIGNED_OUT");
            users.findById(session.getUserId()).ifPresent(user ->
                    auditService.recordAs(user, "auth.logout", "User", user.getId(), "Signed out"));
        });
    }

    @Transactional(readOnly = true)
    public UserSession find(String sessionId) {
        return sessions.findById(sessionId)
                .orElseThrow(() -> new ResourceNotFoundException("Session not found: " + sessionId));
    }

    @Transactional
    public int endAll(Long userId, String reason) {
        return sessions.revokeAllForUser(userId, LocalDateTime.now(), reason);
    }

    @Transactional
    public int endOthers(Long userId, String keepSessionId, String reason) {
        int ended = sessions.revokeOthersForUser(userId, keepSessionId, LocalDateTime.now(), reason);
        if ("SIGNED_OUT_ELSEWHERE".equals(reason)) {
            auditService.record("auth.logout.others", "User", userId, "Signed out " + ended + " other devices");
        }
        return ended;
    }

    @Transactional(readOnly = true)
    public List<UserSession> activeFor(Long userId) {
        return sessions.findActiveByUser(userId, LocalDateTime.now());
    }

    @Transactional(readOnly = true)
    public List<UserSession> active() {
        return sessions.findActive(LocalDateTime.now());
    }

    /** Part of the sign-in transaction, which commits even when the sign-in is refused. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordAttempt(String email, Long userId, SignInAttempt.Result result, ClientInfo client) {
        SignInAttempt attempt = new SignInAttempt();
        attempt.setEmail(email == null ? "" : email.length() > 120 ? email.substring(0, 120) : email);
        attempt.setUserId(userId);
        attempt.setSuccess(result == SignInAttempt.Result.SUCCESS);
        attempt.setReason(result);
        attempt.setIpAddress(client.ip());
        attempt.setUserAgent(client.userAgent());
        attempt.setCreatedAt(LocalDateTime.now());
        attempts.save(attempt);
    }

    /**
     * A sign-in refused because its key is locked. The attempts refused during one lock share a row per account
     * (and one for emails without an account) that counts them, so someone hammering a locked key cannot grow
     * the table by a row per request.
     *
     * @param window names the locked key and the start of its lock
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void recordLocked(String email, Long userId, String window, ClientInfo client) {
        // One row per lock and account: an address lock refuses attempts at many accounts, and each account's
        // attempts stay under its own email and retention. Emails without an account share one row per lock.
        String lockWindow = sha256(window + "|" + (userId == null ? "-" : userId));
        Timestamp now = Timestamp.valueOf(LocalDateTime.now());
        String count = "update " + attemptsTable + " set attempt_count = attempt_count + 1, created_datetime = ?"
                + " where lock_window = ?";
        if (jdbc.update(count, now, lockWindow) > 0) {
            return;
        }
        String trimmed = email == null ? "" : email.length() > 120 ? email.substring(0, 120) : email;
        int inserted = jdbc.update("insert into " + attemptsTable + " (email, user_id, success, reason, ip_address, user_agent,"
                        + " created_datetime, attempt_count, lock_window) values (?, ?, false, ?, ?, ?, ?, 1, ?) on conflict do nothing",
                trimmed, userId, SignInAttempt.Result.LOCKED.name(), client.ip(), client.userAgent(), now, lockWindow);
        if (inserted == 0) {
            // A parallel refused attempt created the row first
            jdbc.update(count, now, lockWindow);
        }
    }

    private static String sha256(String value) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
