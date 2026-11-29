package com.araskos.ecommerce.dashboard;

import com.araskos.ecommerce.order.dto.OrderResponse;
import com.araskos.ecommerce.stock.dto.StockResponse;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public record DashboardResponse(
        long productCount,
        long customerCount,
        long orderCount,
        BigDecimal revenueLast30Days,
        BigDecimal revenuePrevious30Days,
        int ordersLast30Days,
        int ordersPrevious30Days,
        BigDecimal inventoryValue,
        int lowStockCount,
        List<DailySales> salesLast14Days,
        List<TopProduct> topProducts,
        List<StockResponse> lowStockProducts,
        List<OrderResponse> recentOrders
) {
    public record DailySales(LocalDate date, BigDecimal total, int orders) {
    }

    public record TopProduct(Long productId, String name, int quantity, BigDecimal revenue) {
    }
}
