package com.araskos.ecommerce.session;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/** One refresh token of a session, stored as its hash. A used token must never come back. */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "session_refresh_tokens")
public class RefreshToken {

    @Id
    @Column(name = "token_hash", length = 64)
    private String tokenHash;

    @Column(name = "session_id", length = 36, nullable = false)
    private String sessionId;

    @Column(name = "created_datetime", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "used_datetime")
    private LocalDateTime usedAt;
}
