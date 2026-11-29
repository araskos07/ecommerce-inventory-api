package com.araskos.ecommerce.purchase;

public enum PurchaseStatus {
    RECEIVED,          // goods are in stock
    PENDING_APPROVAL,  // above the approval threshold, waiting for a manager
    REJECTED           // a manager declined it; stock was never added
}
