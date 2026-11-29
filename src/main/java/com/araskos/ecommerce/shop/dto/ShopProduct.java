package com.araskos.ecommerce.shop.dto;

import com.araskos.ecommerce.product.Product;
import com.araskos.ecommerce.stock.Stock;

import java.math.BigDecimal;

/**
 * What shoppers see about a product. Internal data such as exact stock levels,
 * reorder thresholds and purchase costs is deliberately left out.
 */
public record ShopProduct(
        Long id,
        String name,
        String sku,
        String description,
        Long categoryId,
        String categoryName,
        BigDecimal price,
        String imageUrl,
        Availability availability,
        int maxQuantity
) {
    public enum Availability { IN_STOCK, LOW_STOCK, OUT_OF_STOCK }

    private static final int MAX_PER_ORDER = 10;

    public static ShopProduct from(Product p, Stock stock) {
        int qty = stock != null ? stock.getQuantity() : 0;
        Availability availability = qty == 0 ? Availability.OUT_OF_STOCK
                : stock.isLow() ? Availability.LOW_STOCK : Availability.IN_STOCK;
        return new ShopProduct(p.getId(), p.getName(), p.getSku(), p.getDescription(),
                p.getCategory() != null ? p.getCategory().getId() : null,
                p.getCategory() != null ? p.getCategory().getName() : null,
                p.getCurrentPrice(), p.getImageUrl(), availability, Math.min(qty, MAX_PER_ORDER));
    }
}
