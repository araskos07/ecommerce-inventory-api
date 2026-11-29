package com.araskos.ecommerce.address.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record AddressRequest(
        @NotBlank(message = "Title is required") @Size(max = 50) String title,
        @NotBlank(message = "Address line is required") @Size(max = 255) String addressLine,
        @Size(max = 80) String district,
        @NotBlank(message = "City is required") @Size(max = 80) String city,
        @Size(max = 15) String postalCode,
        @NotBlank(message = "Country is required") @Size(max = 60) String country
) {
}
