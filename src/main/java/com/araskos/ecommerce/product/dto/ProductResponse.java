package com.araskos.ecommerce.product.dto;

import com.araskos.ecommerce.product.Product;
import com.araskos.ecommerce.stock.Stock;

import java.math.BigDecimal;
import java.time.LocalDateTime;

public record ProductResponse(
        Long id,
        String name,
        String sku,
        String description,
        Long categoryId,
        String categoryName,
        BigDecimal price,
        int stockQuantity,
        int lowStockThreshold,
        boolean lowStock,
        String imageUrl,
        LocalDateTime createdAt,
        LocalDateTime updatedAt
) {
    public static ProductResponse from(Product p, Stock stock) {
        int quantity = stock != null ? stock.getQuantity() : 0;
        int threshold = stock != null ? stock.getLowStockThreshold() : 0;
        return new ProductResponse(
                p.getId(), p.getName(), p.getSku(), p.getDescription(),
                p.getCategory() != null ? p.getCategory().getId() : null,
                p.getCategory() != null ? p.getCategory().getName() : null,
                p.getCurrentPrice(), quantity, threshold, quantity <= threshold, p.getImageUrl(),
                p.getCreatedAt(), p.getUpdatedAt());
    }
}
