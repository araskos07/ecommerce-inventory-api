package com.araskos.ecommerce.product.dto;

import jakarta.validation.constraints.*;

import java.math.BigDecimal;

public record ProductRequest(
        @NotBlank(message = "Name is required") @Size(max = 150) String name,
        @NotBlank(message = "SKU is required") @Size(max = 40)
        @Pattern(regexp = "^[A-Za-z0-9-]+$", message = "SKU may only contain letters, digits and '-'") String sku,
        @Size(max = 1000) String description,
        Long categoryId,
        @NotNull(message = "Price is required") @DecimalMin(value = "0.00", message = "Price cannot be negative")
        @Digits(integer = 10, fraction = 2) BigDecimal price,
        @PositiveOrZero(message = "Low stock threshold cannot be negative") Integer lowStockThreshold
) {
}
