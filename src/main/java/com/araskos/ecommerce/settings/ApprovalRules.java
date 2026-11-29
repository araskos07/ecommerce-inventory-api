package com.araskos.ecommerce.settings;

import java.math.BigDecimal;

/**
 * When an action needs a manager's approval. Editable by the owner in the console.
 *
 * @param purchaseThreshold          purchases with a higher total wait for approval
 * @param stockAdjustmentThreshold   adjustments larger than this many units (up or down) wait for approval
 * @param orderCancelNeedsApproval   whether staff without approval rights must ask before cancelling an order
 */
public record ApprovalRules(BigDecimal purchaseThreshold, int stockAdjustmentThreshold, boolean orderCancelNeedsApproval) {

    public static final ApprovalRules DEFAULTS = new ApprovalRules(new BigDecimal("2500.00"), 15, true);
}
