package com.araskos.ecommerce.category.dto;

import com.araskos.ecommerce.category.Category;

import java.time.LocalDateTime;

// What the API returns: we never expose the entity directly
public record CategoryResponse(
        Long id,
        String name,
        String description,
        Long parentId,
        long productCount,
        LocalDateTime createdAt,
        LocalDateTime updatedAt
) {
    public static CategoryResponse from(Category category) {
        return from(category, 0);
    }

    public static CategoryResponse from(Category category, long productCount) {
        return new CategoryResponse(
                category.getId(),
                category.getName(),
                category.getDescription(),
                category.getParent() != null ? category.getParent().getId() : null,
                productCount,
                category.getCreatedAt(),
                category.getUpdatedAt()
        );
    }
}
