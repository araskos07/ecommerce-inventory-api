package com.araskos.ecommerce.order.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

import java.util.List;

public record OrderRequest(
        @NotNull(message = "Customer is required") Long customerId,
        Long addressId,
        @Size(max = 500) String note,
        @NotEmpty(message = "At least one item is required") List<@Valid Item> items
) {
    public record Item(
            @NotNull(message = "Product is required") Long productId,
            @NotNull @Positive(message = "Quantity must be positive") Integer quantity
    ) {
    }
}
