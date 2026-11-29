package com.araskos.ecommerce.product;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * Price history: a new row is written every time a product's price changes,
 * so old orders and reports can always be explained.
 */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "product_prices")
public class ProductPrice {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "product_id", nullable = false)
    private Product product;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal price;

    @Column(name = "valid_from", nullable = false)
    private LocalDateTime validFrom;

    public ProductPrice(Product product, BigDecimal price) {
        this.product = product;
        this.price = price;
        this.validFrom = LocalDateTime.now();
    }
}
