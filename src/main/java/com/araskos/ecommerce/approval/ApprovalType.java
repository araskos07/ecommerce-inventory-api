package com.araskos.ecommerce.approval;

public enum ApprovalType {
    PURCHASE,          // a purchase above the threshold, stock is added only after approval
    STOCK_ADJUSTMENT,  // a large manual stock correction
    ORDER_CANCEL       // cancelling an order (returns stock, refunds the customer)
}
