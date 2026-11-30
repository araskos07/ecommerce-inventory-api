package com.araskos.ecommerce.auth.reset;

import com.araskos.ecommerce.audit.AuditService;
import com.araskos.ecommerce.auth.PasswordPolicy;
import com.araskos.ecommerce.common.BusinessException;
import com.araskos.ecommerce.security.OpaqueTokens;
import com.araskos.ecommerce.session.SessionService;
import com.araskos.ecommerce.user.User;
import com.araskos.ecommerce.user.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

/**
 * Password reset links. The owner makes one for a staff member and hands it over (there is no email); the link
 * works once, for an hour, and only its hash is stored. Using it sets a new password under the password rules
 * and ends every session of that person. A newer link replaces an older one.
 */
@Service
@RequiredArgsConstructor
public class PasswordResetService {

    static final Duration VALID_FOR = Duration.ofHours(1);
    static final String INVALID = "This reset link is invalid, expired or already used. Ask the owner for a new one.";

    private final PasswordResetLinkRepository links;
    private final UserRepository users;
    private final PasswordEncoder passwordEncoder;
    private final SessionService sessionService;
    private final AuditService auditService;

    /** The token is returned only here; it cannot be read back later. */
    public record Link(String token, Instant expiresAt) {
    }

    /** Who the link is for, so the page can greet them. */
    public record Preview(String name, String email, Instant expiresAt) {
    }

    @Transactional
    public Link issue(User user, Long createdBy) {
        LocalDateTime now = LocalDateTime.now();
        links.closeOpenFor(user.getId(), now);
        String token = OpaqueTokens.newToken();
        PasswordResetLink link = new PasswordResetLink();
        link.setTokenHash(OpaqueTokens.hash(token));
        link.setUserId(user.getId());
        link.setCreatedBy(createdBy);
        link.setCreatedAt(now);
        link.setExpiresAt(now.plus(VALID_FOR));
        links.save(link);
        return new Link(token, instant(link.getExpiresAt()));
    }

    @Transactional(readOnly = true)
    public Preview check(String token) {
        PasswordResetLink link = open(token);
        User user = owner(link);
        return new Preview(user.getFullName(), user.getEmail(), instant(link.getExpiresAt()));
    }

    /** Sets the new password and signs the person out everywhere; the link is used up. */
    @Transactional
    public void complete(String token, String newPassword) {
        PasswordResetLink link = open(token);
        User user = owner(link);
        PasswordPolicy.check(newPassword, user.getEmail());
        LocalDateTime now = LocalDateTime.now();
        if (links.use(link.getTokenHash(), now) != 1) {
            throw new BusinessException(INVALID);
        }
        links.closeOpenFor(user.getId(), now);
        // The account row first, then the sessions: the same order as every other password change
        user.setPasswordHash(passwordEncoder.encode(newPassword));
        users.saveAndFlush(user);
        sessionService.endAll(user.getId(), "PASSWORD_RESET");
        auditService.recordAs(user, "auth.password-reset", "User", user.getId(), "Set a new password with a reset link");
    }

    private PasswordResetLink open(String token) {
        if (!OpaqueTokens.wellFormed(token)) {
            throw new BusinessException(INVALID);
        }
        return links.findById(OpaqueTokens.hash(token)).filter(l -> l.isOpen(LocalDateTime.now()))
                .orElseThrow(() -> new BusinessException(INVALID));
    }

    private User owner(PasswordResetLink link) {
        return users.findByIdAndDeletedAtIsNull(link.getUserId()).filter(u -> u.getRole().isStaff())
                .orElseThrow(() -> new BusinessException(INVALID));
    }

    private static Instant instant(LocalDateTime at) {
        return at.atZone(ZoneId.systemDefault()).toInstant();
    }
}
