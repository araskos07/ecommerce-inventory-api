package com.araskos.ecommerce.stock.dto;

import com.araskos.ecommerce.stock.MovementType;
import com.araskos.ecommerce.stock.StockMovement;

import java.time.LocalDateTime;

public record StockMovementResponse(
        Long id,
        Long productId,
        String productName,
        MovementType type,
        int quantityChange,
        int quantityAfter,
        String reference,
        LocalDateTime createdAt
) {
    public static StockMovementResponse from(StockMovement m) {
        return new StockMovementResponse(m.getId(), m.getProduct().getId(), m.getProduct().getName(),
                m.getType(), m.getQuantityChange(), m.getQuantityAfter(), m.getReference(), m.getCreatedAt());
    }
}
