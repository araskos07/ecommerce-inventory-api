package com.araskos.ecommerce.user.dto;

import com.araskos.ecommerce.user.Role;
import jakarta.validation.constraints.*;

public record UpdateUserRequest(
        @NotBlank(message = "First name is required") @Size(max = 60) String firstName,
        @NotBlank(message = "Last name is required") @Size(max = 60) String lastName,
        @NotBlank(message = "Email is required") @Email(message = "Email is not valid") @Size(max = 120) String email,
        @Pattern(regexp = "^\\+?[0-9 ]{7,20}$", message = "Phone number is not valid") String phone,
        Role role
) {
}
