package com.araskos.ecommerce.user;

import java.util.EnumSet;
import java.util.Set;

import static com.araskos.ecommerce.user.Permission.*;

/**
 * The staff hierarchy, from most to least powerful. Each role has a fixed set of permissions.
 * CUSTOMER records are people the shop sells to; they cannot sign in.
 */
public enum Role {

    OWNER("Owner", EnumSet.allOf(Permission.class)),

    MANAGER("Manager", EnumSet.complementOf(EnumSet.of(STAFF_MANAGE, AUDIT_VIEW, SETTINGS_MANAGE))),

    WAREHOUSE("Warehouse", EnumSet.of(DASHBOARD_VIEW, PRODUCTS_VIEW, STOCK_VIEW, STOCK_ADJUST,
            PURCHASES_VIEW, PURCHASES_CREATE, ORDERS_VIEW, ORDERS_FULFIL, CATEGORIES_VIEW, ASSISTANT_USE)),

    SALES("Sales", EnumSet.of(DASHBOARD_VIEW, ORDERS_VIEW, ORDERS_CREATE, ORDERS_CANCEL, CUSTOMERS_VIEW,
            CUSTOMERS_MANAGE, PRODUCTS_VIEW, STOCK_VIEW, CATEGORIES_VIEW, ASSISTANT_USE)),

    CUSTOMER("Customer", EnumSet.noneOf(Permission.class));

    private final String label;
    private final Set<Permission> permissions;

    Role(String label, Set<Permission> permissions) {
        this.label = label;
        this.permissions = permissions;
    }

    public String label() {
        return label;
    }

    public Set<Permission> permissions() {
        return permissions;
    }

    public boolean isStaff() {
        return this != CUSTOMER;
    }

    public boolean can(Permission permission) {
        return permissions.contains(permission);
    }
}
