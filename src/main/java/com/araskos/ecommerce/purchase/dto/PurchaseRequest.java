package com.araskos.ecommerce.purchase.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public record PurchaseRequest(
        @NotBlank(message = "Supplier is required") @Size(max = 120) String supplierName,
        @Size(max = 40) String invoiceNumber,
        @PastOrPresent(message = "Purchase date cannot be in the future") LocalDate purchaseDate,
        @Size(max = 500) String note,
        @NotEmpty(message = "At least one item is required") List<@Valid Item> items
) {
    public record Item(
            @NotNull(message = "Product is required") Long productId,
            @NotNull @Positive(message = "Quantity must be positive") Integer quantity,
            @NotNull @DecimalMin(value = "0.00", message = "Unit cost cannot be negative")
            @Digits(integer = 10, fraction = 2) BigDecimal unitCost
    ) {
    }
}
