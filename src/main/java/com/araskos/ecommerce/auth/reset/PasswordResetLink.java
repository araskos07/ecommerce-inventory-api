package com.araskos.ecommerce.auth.reset;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/** A password reset link the owner created for a staff member, stored as the hash of its token. */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "password_reset_links")
public class PasswordResetLink {

    @Id
    @Column(name = "token_hash", length = 64)
    private String tokenHash;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "created_by")
    private Long createdBy;

    @Column(name = "created_datetime", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "expires_datetime", nullable = false)
    private LocalDateTime expiresAt;

    /** When the link was used, or replaced by a newer link. */
    @Column(name = "used_datetime")
    private LocalDateTime usedAt;

    public boolean isOpen(LocalDateTime now) {
        return usedAt == null && expiresAt.isAfter(now);
    }
}
