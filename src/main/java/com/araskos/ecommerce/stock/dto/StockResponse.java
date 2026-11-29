package com.araskos.ecommerce.stock.dto;

import com.araskos.ecommerce.stock.Stock;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public record StockResponse(
        Long productId,
        String productName,
        String sku,
        String categoryName,
        int quantity,
        int lowStockThreshold,
        boolean lowStock,
        BigDecimal unitPrice,
        BigDecimal stockValue,
        LocalDateTime updatedAt
) {
    public static StockResponse from(Stock s) {
        var p = s.getProduct();
        BigDecimal price = p.getCurrentPrice();
        return new StockResponse(p.getId(), p.getName(), p.getSku(),
                p.getCategory() != null ? p.getCategory().getName() : null,
                s.getQuantity(), s.getLowStockThreshold(), s.isLow(),
                price, price.multiply(BigDecimal.valueOf(s.getQuantity())), s.getUpdatedAt());
    }
}
