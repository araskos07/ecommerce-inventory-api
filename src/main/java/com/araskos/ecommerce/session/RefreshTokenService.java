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
 * <p>
 * The one exception is two tabs of one browser refreshing at the same moment: both send the same cookie, one wins,
 * and the other arrives with the token that was just replaced. That token is accepted once more within
 * {@link #GRACE} while the token that replaced it is unused; the late tab gets an access token but no new
 * refresh token, because the browser already holds the newest one from the answer to the first tab.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RefreshTokenService {

    static final String REUSED = "REFRESH_TOKEN_REUSED";
    static final java.time.Duration GRACE = java.time.Duration.ofSeconds(10);

    private final RefreshTokenRepository tokens;
    private final UserSessionRepository sessions;
    private final UserRepository users;
    private final AuditService auditService;

    /** The outcome of a refresh. */
    public sealed interface Rotation permits Rotated, Reused, Invalid, Grace {
    }

    /** The session lives on; {@code token} is the next refresh token. */
    public record Rotated(UserSession session, User user, String token) implements Rotation {
    }

    /** The token was already used; the session has been ended. */
    public record Reused(String sessionId) implements Rotation {
    }

    /** The just-replaced token of a tab that refreshed at the same moment: an access token, no new refresh token. */
    public record Grace(UserSession session, User user) implements Rotation {
    }

    /** Unknown token, or the session or account has ended. */
    public record Invalid() implements Rotation {
    }

    /** A new token for a session that was just started, in the sign-in transaction. */
    @Transactional(propagation = Propagation.MANDATORY)
    public String issue(String sessionId) {
        return issue(sessionId, OpaqueTokens.newToken());
    }

    private String issue(String sessionId, String token) {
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
        if (row == null) {
            return new Invalid();
        }
        String sessionId = row.getSessionId();
        LocalDateTime now = LocalDateTime.now();
        String next = OpaqueTokens.newToken();
        if (row.getUsedAt() != null || tokens.markUsed(hash, now, OpaqueTokens.hash(next)) == 0) {
            String successor = tokens.successorOf(hash).orElse(null);
            // The replacing token is locked first, then the second chance is taken: a renewal with the replacing
            // token that committed before makes this fail, and one that comes later waits for this transaction
            if (successor != null && tokens.holdUnused(successor) == 1 && tokens.useGrace(hash, now, now.minus(GRACE)) == 1) {
                Rotation grace = graceFor(sessionId, successor, now);
                if (grace != null) {
                    return grace;
                }
            }
            endAfterReuse(sessionId, now);
            return new Reused(sessionId);
        }
        // The session row is never written back from a copy read earlier: renewing is a conditional update that
        // only touches an open session, and it locks the row, so a revocation running at the same time either
        // committed first (nothing is renewed) or waits and is applied after this one. Revocation always wins.
        if (sessions.touchIfOpen(sessionId, now) == 0) {
            return new Invalid();
        }
        UserSession session = sessions.findById(sessionId).orElse(null);
        User user = session == null ? null
                : users.findByIdAndDeletedAtIsNull(session.getUserId()).filter(u -> u.getRole().isStaff()).orElse(null);
        if (user == null) {
            return new Invalid();
        }
        return new Rotated(session, user, issue(sessionId, next));
    }

    /** The grace answer, Invalid when the session has ended, or null when the replacing token was used meanwhile. */
    private Rotation graceFor(String sessionId, String successor, LocalDateTime now) {
        if (sessions.touchIfOpen(sessionId, now) == 0) {
            return new Invalid();
        }
        // Checked again with the session row locked; the lock on the replacing token keeps this true
        if (tokens.countUnused(successor) != 1) {
            return null;
        }
        UserSession session = sessions.findById(sessionId).orElse(null);
        User user = session == null ? null
                : users.findByIdAndDeletedAtIsNull(session.getUserId()).filter(u -> u.getRole().isStaff()).orElse(null);
        return user == null ? new Invalid() : new Grace(session, user);
    }

    /** The session a token (used or not) belongs to, for signing out with the cookie. */
    @Transactional(readOnly = true)
    public Optional<String> sessionOf(String token) {
        if (!OpaqueTokens.wellFormed(token)) {
            return Optional.empty();
        }
        return tokens.findById(OpaqueTokens.hash(token)).map(RefreshToken::getSessionId);
    }

    private void endAfterReuse(String sessionId, LocalDateTime now) {
        if (sessions.revokeIfOpen(sessionId, now, REUSED) == 0) {
            return;
        }
        log.warn("A used refresh token was presented again; ended session {}", sessionId);
        sessions.findById(sessionId).flatMap(s -> users.findById(s.getUserId())).ifPresent(user -> auditService.recordAs(user,
                "auth.refresh.reuse", "User", user.getId(), "A used sign-in renewal was presented again; the session was ended"));
    }
}
