package com.araskos.ecommerce.auth.dto;

import com.araskos.ecommerce.user.Permission;
import com.araskos.ecommerce.user.dto.UserResponse;

import java.time.Instant;
import java.util.Set;

public record AuthResponse(String token, Instant expiresAt, UserResponse user, Set<Permission> permissions) {
}
