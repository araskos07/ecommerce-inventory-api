package com.araskos.ecommerce.stock;

import com.araskos.ecommerce.product.Product;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.LocalDateTime;

/** Current quantity on hand for one product. */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "stocks")
public class Stock {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "product_id", nullable = false, unique = true)
    private Product product;

    @Column(nullable = false)
    private int quantity;

    // When quantity drops to this level, the product is flagged as "low stock"
    @Column(name = "low_stock_threshold", nullable = false)
    private int lowStockThreshold;

    // Optimistic locking: two parallel sales cannot overwrite each other's stock change
    @Version
    private Long version;

    @UpdateTimestamp
    @Column(name = "updated_datetime")
    private LocalDateTime updatedAt;

    public Stock(Product product, int lowStockThreshold) {
        this.product = product;
        this.lowStockThreshold = lowStockThreshold;
    }

    public boolean isLow() {
        return quantity <= lowStockThreshold;
    }
}
