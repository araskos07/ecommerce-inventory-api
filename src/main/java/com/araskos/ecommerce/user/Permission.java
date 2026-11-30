package com.araskos.ecommerce.user;

/** Fine-grained actions. Controllers check these with @PreAuthorize("hasAuthority('...')"). */
public enum Permission {
    DASHBOARD_VIEW,
    ORDERS_VIEW, ORDERS_CREATE, ORDERS_FULFIL, ORDERS_CANCEL,
    CUSTOMERS_VIEW, CUSTOMERS_MANAGE,
    PRODUCTS_VIEW, PRODUCTS_MANAGE,
    CATEGORIES_VIEW, CATEGORIES_MANAGE,
    STOCK_VIEW, STOCK_ADJUST,
    PURCHASES_VIEW, PURCHASES_CREATE,
    REPORTS_VIEW,
    APPROVALS_DECIDE,
    STAFF_MANAGE, AUDIT_VIEW, SETTINGS_MANAGE,
    // Asking the in-app assistant; its tools still check the permission of the data they read
    ASSISTANT_USE
}
