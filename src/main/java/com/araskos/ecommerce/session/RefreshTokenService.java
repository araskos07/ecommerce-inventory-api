package com.araskos.ecommerce.session;

import com.araskos.ecommerce.audit.AuditService;
import com.araskos.ecommerce.security.OpaqueTokens;
import com.araskos.ecommerce.user.User;
import com.araskos.ecommerce.user.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Optional;

/**
 * Refresh tokens bound to a session row. Each refresh uses up the presented token and hands out the next one.
 * A token presented a second time can only be a copy (the browser always holds the newest one), so the whole
 * session is ended and the event is audited.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RefreshTokenService {

    static final String REUSED = "REFRESH_TOKEN_REUSED";

    private final RefreshTokenRepository tokens;
    private final UserSessionRepository sessions;
    private final UserRepository users;
    private final AuditService auditService;

    /** The outcome of a refresh. */
    public sealed interface Rotation permits Rotated, Reused, Invalid {
    }

    /** The session lives on; {@code token} is the next refresh token. */
    public record Rotated(UserSession session, User user, String token) implements Rotation {
    }

    /** The token was already used; the session has been ended. */
    public record Reused(String sessionId) implements Rotation {
    }

    /** Unknown token, or the session or account has ended. */
    public record Invalid() implements Rotation {
    }

    /** A new token for a session that was just started, in the sign-in transaction. */
    @Transactional(propagation = Propagation.MANDATORY)
    public String issue(String sessionId) {
        String token = OpaqueTokens.newToken();
        RefreshToken row = new RefreshToken();
        row.setTokenHash(OpaqueTokens.hash(token));
        row.setSessionId(sessionId);
        row.setCreatedAt(LocalDateTime.now());
        tokens.save(row);
        return token;
    }

    /**
     * Uses up the token and issues the next one. Marking the token used is a conditional update, so of two
     * refreshes with the same token exactly one succeeds and the other counts as reuse.
     */
    @Transactional
    public Rotation rotate(String token) {
        if (!OpaqueTokens.wellFormed(token)) {
            return new Invalid();
        }
        String hash = OpaqueTokens.hash(token);
        RefreshToken row = tokens.findById(hash).orElse(null);
        UserSession session = row == null ? null : sessions.findById(row.getSessionId()).orElse(null);
        if (session == null) {
            return new Invalid();
        }
        LocalDateTime now = LocalDateTime.now();
        if (row.getUsedAt() != null || tokens.markUsed(hash, now) == 0) {
            endAfterReuse(session, now);
            return new Reused(session.getId());
        }
        if (!session.isActive(now)) {
            return new Invalid();
        }
        User user = users.findByIdAndDeletedAtIsNull(session.getUserId()).filter(u -> u.getRole().isStaff()).orElse(null);
        if (user == null) {
            return new Invalid();
        }
        session.setLastSeenAt(now);
        return new Rotated(session, user, issue(session.getId()));
    }

    /** The session a token (used or not) belongs to, for signing out with the cookie. */
    @Transactional(readOnly = true)
    public Optional<String> sessionOf(String token) {
        if (!OpaqueTokens.wellFormed(token)) {
            return Optional.empty();
        }
        return tokens.findById(OpaqueTokens.hash(token)).map(RefreshToken::getSessionId);
    }

    private void endAfterReuse(UserSession session, LocalDateTime now) {
        if (session.getRevokedAt() != null) {
            return;
        }
        session.setRevokedAt(now);
        session.setRevokedReason(REUSED);
        log.warn("A used refresh token was presented again; ended session {}", session.getId());
        users.findById(session.getUserId()).ifPresent(user -> auditService.recordAs(user, "auth.refresh.reuse", "User",
                user.getId(), "A used sign-in renewal was presented again; the session was ended"));
    }
}
