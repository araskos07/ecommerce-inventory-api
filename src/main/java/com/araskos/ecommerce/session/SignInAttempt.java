package com.araskos.ecommerce.session;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/** One sign-in attempt, successful or not. Kept for 90 days for the owner's security page. */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "sign_in_attempts")
public class SignInAttempt {

    public enum Result { SUCCESS, WRONG_PASSWORD, UNKNOWN_ACCOUNT, NOT_STAFF, LOCKED }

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

    @Column(name = "created_datetime", nullable = false)
    private LocalDateTime createdAt;
}
