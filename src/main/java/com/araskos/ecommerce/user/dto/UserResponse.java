package com.araskos.ecommerce.user.dto;

import com.araskos.ecommerce.user.Role;
import com.araskos.ecommerce.user.User;

import java.time.LocalDateTime;

// Note: the password hash is intentionally not part of the response
public record UserResponse(
        Long id,
        String firstName,
        String lastName,
        String fullName,
        String email,
        String phone,
        Role role,
        String roleLabel,
        LocalDateTime lastLoginAt,
        LocalDateTime createdAt
) {
    public static UserResponse from(User user) {
        return new UserResponse(user.getId(), user.getFirstName(), user.getLastName(), user.getFullName(),
                user.getEmail(), user.getPhone(), user.getRole(), user.getRole().label(), user.getLastLoginAt(), user.getCreatedAt());
    }

    public UserResponse withLastLoginAt(LocalDateTime at) {
        return new UserResponse(id, firstName, lastName, fullName, email, phone, role, roleLabel, at, createdAt);
    }
}
