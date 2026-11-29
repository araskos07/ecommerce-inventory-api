package com.araskos.ecommerce.auth.dto;

import com.araskos.ecommerce.user.dto.UserResponse;

import java.time.Instant;

public record AuthResponse(String token, Instant expiresAt, UserResponse user) {
}
