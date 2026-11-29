package com.araskos.ecommerce.stock;

public enum MovementType {
    PURCHASE,      // stock in from a supplier
    SALE,          // stock out because of an order
    SALE_CANCEL,   // stock back in because an order was cancelled
    ADJUSTMENT     // manual correction (count, damage, loss...)
}
