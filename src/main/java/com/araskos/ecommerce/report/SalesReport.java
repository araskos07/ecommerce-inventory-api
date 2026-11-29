package com.araskos.ecommerce.report;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public record SalesReport(
        LocalDate from,
        LocalDate to,
        BigDecimal revenue,
        int orders,
        int unitsSold,
        BigDecimal averageOrderValue,
        int cancelledOrders,
        List<Slice> byCategory,
        List<Slice> byMonth,
        List<CustomerTotal> topCustomers
) {
    public record Slice(String label, BigDecimal revenue, int units) {
    }

    public record CustomerTotal(Long customerId, String name, String email, int orders, BigDecimal revenue) {
    }
}
