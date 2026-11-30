package com.araskos.ecommerce.user;

import com.araskos.ecommerce.common.BaseEntity;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "users")
public class User extends BaseEntity {

    @Column(name = "first_name", nullable = false, length = 60)
    private String firstName;

    @Column(name = "last_name", nullable = false, length = 60)
    private String lastName;

    @Column(nullable = false, length = 120)
    private String email;

    @Column(length = 20)
    private String phone;

    // Only the BCrypt hash is stored, never the password itself
    @Column(name = "password_hash", nullable = false)
    private String passwordHash;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Role role = Role.CUSTOMER;

    @Column(name = "last_login_datetime")
    private java.time.LocalDateTime lastLoginAt;

    // Optimistic locking: a write based on an outdated copy of the account fails instead of
    // restoring an old password hash or role
    @Version
    private Long version;

    public String getFullName() {
        return firstName + " " + lastName;
    }
}
