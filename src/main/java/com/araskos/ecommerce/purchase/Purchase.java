package com.araskos.ecommerce.purchase;

import com.araskos.ecommerce.common.BaseEntity;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/** A purchase (goods received from a supplier). Saving one increases stock. */
@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "buying")
public class Purchase extends BaseEntity {

    @Column(name = "supplier_name", nullable = false, length = 120)
    private String supplierName;

    // The supplier name as purchases are grouped for the 24-hour approval totals (ADR 0009)
    @Column(name = "supplier_key", length = 120)
    private String supplierKey;

    // Who booked the purchase; null for the system and for rows older than V12
    @Column(name = "created_by")
    private Long createdById;

    @Column(name = "invoice_number", length = 40)
    private String invoiceNumber;

    @Column(name = "purchase_date", nullable = false)
    private LocalDate purchaseDate;

    @Column(name = "total_amount", nullable = false, precision = 14, scale = 2)
    private BigDecimal totalAmount = BigDecimal.ZERO;

    @Column(length = 500)
    private String note;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private PurchaseStatus status = PurchaseStatus.RECEIVED;

    @OneToMany(mappedBy = "purchase", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<PurchaseItem> items = new ArrayList<>();

    public void addItem(PurchaseItem item) {
        item.setPurchase(this);
        items.add(item);
        totalAmount = totalAmount.add(item.getLineTotal());
    }
}
