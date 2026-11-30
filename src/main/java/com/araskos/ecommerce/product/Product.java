package com.araskos.ecommerce.product;

import com.araskos.ecommerce.category.Category;
import com.araskos.ecommerce.common.BaseEntity;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;

@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "products")
public class Product extends BaseEntity {

    @Column(nullable = false, length = 150)
    private String name;

    // Stock Keeping Unit: the unique code used in the warehouse
    @Column(nullable = false, length = 40)
    private String sku;

    @Column(length = 1000)
    private String description;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "category_id")
    private Category category;

    // The current selling price. Every change is also recorded in product_prices.
    @Column(name = "current_price", nullable = false, precision = 12, scale = 2)
    private BigDecimal currentPrice;

    // Public URL of the uploaded product photo, e.g. /uploads/products/12-3f9c.webp
    @Column(name = "image_url", length = 255)
    private String imageUrl;

    // Optimistic locking: saving the image or details from an outdated copy fails instead of
    // putting back an old price, name or category
    @Version
    private Long version;
}
