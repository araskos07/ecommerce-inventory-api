package com.araskos.ecommerce.stock.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record StockAdjustmentRequest(
        @NotNull(message = "Product is required") Long productId,
        @NotNull(message = "Quantity change is required") Integer quantityChange,
        @NotBlank(message = "Reason is required") @Size(max = 120) String reason
) {
}
