package com.araskos.ecommerce.session;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.ColumnDefault;

import java.time.LocalDateTime;

/**
 * One sign-in attempt, successful or not, for the owner's security page. Attempts refused while a key is
 * locked share one row per lock, with their number in {@code attemptCount}. Kept for 90 days, failures
 * that name no account for 30.
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "sign_in_attempts")
public class SignInAttempt {

    public enum Result { SUCCESS, WRONG_PASSWORD, UNKNOWN_ACCOUNT, NOT_STAFF, LOCKED, WRONG_CODE }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 120)
    private String email;

    @Column(name = "user_id")
    private Long userId;

    @Column(nullable = false)
    private boolean success;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private Result reason;

    @Column(name = "ip_address", length = 64)
    private String ipAddress;

    @Column(name = "user_agent", length = 400)
    private String userAgent;

    /** When the attempt was made; for a row of refused attempts, when the latest of them was made. */
    @Column(name = "created_datetime", nullable = false)
    private LocalDateTime createdAt;

    @ColumnDefault("1")
    @Column(name = "attempt_count", nullable = false)
    private int attemptCount = 1;

    /** Set only on the row that stands for the attempts refused during one lock: a hash of the key and window. */
    @Column(name = "lock_window", length = 64, unique = true)
    private String lockWindow;
}
