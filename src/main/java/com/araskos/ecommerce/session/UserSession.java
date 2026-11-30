package com.araskos.ecommerce.session;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/** One signed-in device. The id is written into the token as its "jti" claim. */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "user_sessions")
public class UserSession {

    @Id
    @Column(length = 36)
    private String id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "ip_address", length = 64)
    private String ipAddress;

    @Column(name = "user_agent", length = 400)
    private String userAgent;

    @Column(name = "created_datetime", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "last_seen_datetime", nullable = false)
    private LocalDateTime lastSeenAt;

    @Column(name = "expires_datetime", nullable = false)
    private LocalDateTime expiresAt;

    @Column(name = "revoked_datetime")
    private LocalDateTime revokedAt;

    // SIGNED_OUT, SIGNED_OUT_ELSEWHERE, PASSWORD_CHANGED, ENDED_BY_OWNER, ACCOUNT_CHANGED, TWO_FACTOR_REQUIRED, ...
    @Column(name = "revoked_reason", length = 40)
    private String revokedReason;

    /** The sign-in that opened this session included a second factor (authenticator or recovery code). */
    @org.hibernate.annotations.ColumnDefault("false")
    @Column(name = "second_factor", nullable = false)
    private boolean secondFactor;

    public boolean isActive(LocalDateTime now) {
        return revokedAt == null && expiresAt.isAfter(now);
    }
}
