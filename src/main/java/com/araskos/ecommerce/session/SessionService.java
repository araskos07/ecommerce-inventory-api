package com.araskos.ecommerce.session;

import com.araskos.ecommerce.common.ResourceNotFoundException;
import com.araskos.ecommerce.user.User;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Signed-in devices. Tokens stay stateless for speed, but each carries a session id that is checked
 * on every request, so ending a session takes effect at once instead of when the token expires.
 */
@Service
@RequiredArgsConstructor
public class SessionService {

    private final UserSessionRepository sessions;
    private final SignInAttemptRepository attempts;
    private final com.araskos.ecommerce.audit.AuditService auditService;

    @Transactional(propagation = Propagation.MANDATORY)
    public UserSession start(User user, ClientInfo client, LocalDateTime expiresAt) {
        LocalDateTime now = LocalDateTime.now();
        UserSession session = new UserSession();
        session.setId(UUID.randomUUID().toString());
        session.setUserId(user.getId());
        session.setIpAddress(client.ip());
        session.setUserAgent(client.userAgent());
        session.setCreatedAt(now);
        session.setLastSeenAt(now);
        session.setExpiresAt(expiresAt);
        return sessions.save(session);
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
}
