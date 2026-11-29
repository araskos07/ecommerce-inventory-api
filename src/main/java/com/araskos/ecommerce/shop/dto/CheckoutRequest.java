package com.araskos.ecommerce.shop.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;

import java.util.List;

/** A customer's checkout. The customer id comes from the login token, never from the request body. */
public record CheckoutRequest(
        @NotNull(message = "Choose a delivery address") Long addressId,
        @Size(max = 500) String note,
        @NotEmpty(message = "Your cart is empty") List<@Valid Item> items
) {
    public record Item(
            @NotNull Long productId,
            @NotNull @Positive @Max(value = 10, message = "You can order at most 10 of one product") Integer quantity
    ) {
    }
}
