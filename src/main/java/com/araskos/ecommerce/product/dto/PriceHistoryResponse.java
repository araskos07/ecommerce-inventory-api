package com.araskos.ecommerce.product.dto;

import com.araskos.ecommerce.product.ProductPrice;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public record PriceHistoryResponse(Long id, BigDecimal price, LocalDateTime validFrom) {

    public static PriceHistoryResponse from(ProductPrice price) {
        return new PriceHistoryResponse(price.getId(), price.getPrice(), price.getValidFrom());
    }
}
