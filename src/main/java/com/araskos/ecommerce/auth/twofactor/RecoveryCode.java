package com.araskos.ecommerce.auth.twofactor;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;

/** One single-use recovery code, stored as its hash. */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "staff_recovery_codes")
public class RecoveryCode {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "code_hash", length = 64, nullable = false, unique = true)
    private String codeHash;

    @Column(name = "created_datetime", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "used_datetime")
    private LocalDateTime usedAt;
}
