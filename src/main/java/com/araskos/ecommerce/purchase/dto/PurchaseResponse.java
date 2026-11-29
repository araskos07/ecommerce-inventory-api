package com.araskos.ecommerce.purchase.dto;

import com.araskos.ecommerce.purchase.Purchase;
import com.araskos.ecommerce.purchase.PurchaseItem;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

public record PurchaseResponse(
        Long id,
        String supplierName,
        String invoiceNumber,
        LocalDate purchaseDate,
        BigDecimal totalAmount,
        String note,
        com.araskos.ecommerce.purchase.PurchaseStatus status,
        int itemCount,
        List<Item> items,
        LocalDateTime createdAt
) {
    public record Item(Long productId, String productName, String sku, int quantity,
                       BigDecimal unitCost, BigDecimal lineTotal) {
        static Item from(PurchaseItem i) {
            return new Item(i.getProduct().getId(), i.getProduct().getName(), i.getProduct().getSku(),
                    i.getQuantity(), i.getUnitCost(), i.getLineTotal());
        }
    }

    public static PurchaseResponse from(Purchase p) {
        List<Item> items = p.getItems().stream().map(Item::from).toList();
        return new PurchaseResponse(p.getId(), p.getSupplierName(), p.getInvoiceNumber(), p.getPurchaseDate(),
                p.getTotalAmount(), p.getNote(), p.getStatus(), items.stream().mapToInt(Item::quantity).sum(), items,
                p.getCreatedAt());
    }
}
