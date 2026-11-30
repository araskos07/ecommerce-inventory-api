package com.araskos.ecommerce.auth.twofactor;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.ColumnDefault;

import java.time.LocalDateTime;

/** A staff member's authenticator: the encrypted secret, whether its setup is confirmed, and the last used step. */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "staff_two_factor")
public class TwoFactorSecret {

    @Id
    @Column(name = "user_id")
    private Long userId;

    @Column(name = "secret_cipher", length = 200, nullable = false)
    private String secretCipher;

    /** Empty until the setup is confirmed with a first code. */
    @Column(name = "enabled_datetime")
    private LocalDateTime enabledAt;

    @ColumnDefault("0")
    @Column(name = "last_used_step", nullable = false)
    private long lastUsedStep;

    @Column(name = "created_datetime", nullable = false)
    private LocalDateTime createdAt;

    public boolean isEnabled() {
        return enabledAt != null;
    }
}
