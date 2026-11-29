package com.araskos.ecommerce.dashboard;

import com.araskos.ecommerce.order.Order;
import com.araskos.ecommerce.order.OrderItem;
import com.araskos.ecommerce.order.OrderRepository;
import com.araskos.ecommerce.order.OrderStatus;
import com.araskos.ecommerce.order.dto.OrderResponse;
import com.araskos.ecommerce.product.ProductRepository;
import com.araskos.ecommerce.stock.StockRepository;
import com.araskos.ecommerce.stock.dto.StockResponse;
import com.araskos.ecommerce.user.Role;
import com.araskos.ecommerce.user.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;

@Service
@RequiredArgsConstructor
public class DashboardService {

    private static final int CHART_DAYS = 14;

    private final ProductRepository productRepository;
    private final UserRepository userRepository;
    private final OrderRepository orderRepository;
    private final StockRepository stockRepository;

    @Transactional(readOnly = true)
    public DashboardResponse getSummary() {
        LocalDate today = LocalDate.now();
        List<Order> last60Days = orderRepository.findSince(today.minusDays(59).atStartOfDay(), OrderStatus.CANCELLED);
        var cutoff = today.minusDays(29).atStartOfDay();
        List<Order> last30Days = last60Days.stream().filter(o -> !o.getCreatedAt().isBefore(cutoff)).toList();
        List<Order> previous30Days = last60Days.stream().filter(o -> o.getCreatedAt().isBefore(cutoff)).toList();

        BigDecimal revenue = last30Days.stream()
                .map(Order::getTotalAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        List<StockResponse> stocks = stockRepository.findAllActiveWithProduct().stream()
                .map(StockResponse::from)
                .toList();
        BigDecimal inventoryValue = stocks.stream()
                .map(StockResponse::stockValue)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        List<StockResponse> lowStock = stocks.stream().filter(StockResponse::lowStock).limit(6).toList();

        List<OrderResponse> recentOrders = orderRepository.findAllWithDetails(null).stream()
                .limit(6)
                .map(OrderResponse::from)
                .toList();

        return new DashboardResponse(
                productRepository.countByDeletedAtIsNull(),
                userRepository.countByRoleAndDeletedAtIsNull(Role.CUSTOMER),
                orderRepository.countByDeletedAtIsNull(),
                revenue,
                previous30Days.stream().map(Order::getTotalAmount).reduce(BigDecimal.ZERO, BigDecimal::add),
                last30Days.size(),
                previous30Days.size(),
                inventoryValue,
                (int) stocks.stream().filter(StockResponse::lowStock).count(),
                dailySales(last30Days, today),
                topProducts(last30Days),
                lowStock,
                recentOrders);
    }

    private List<DashboardResponse.DailySales> dailySales(List<Order> orders, LocalDate today) {
        Map<LocalDate, BigDecimal> totals = new TreeMap<>();
        Map<LocalDate, Integer> counts = new HashMap<>();
        for (int i = CHART_DAYS - 1; i >= 0; i--) {
            totals.put(today.minusDays(i), BigDecimal.ZERO);
        }
        for (Order order : orders) {
            LocalDate day = order.getCreatedAt().toLocalDate();
            if (totals.containsKey(day)) {
                totals.merge(day, order.getTotalAmount(), BigDecimal::add);
                counts.merge(day, 1, Integer::sum);
            }
        }
        return totals.entrySet().stream()
                .map(e -> new DashboardResponse.DailySales(e.getKey(), e.getValue(), counts.getOrDefault(e.getKey(), 0)))
                .toList();
    }

    private List<DashboardResponse.TopProduct> topProducts(List<Order> orders) {
        Map<Long, DashboardResponse.TopProduct> byProduct = new HashMap<>();
        for (Order order : orders) {
            for (OrderItem item : order.getItems()) {
                byProduct.merge(item.getProduct().getId(),
                        new DashboardResponse.TopProduct(item.getProduct().getId(), item.getProduct().getName(),
                                item.getQuantity(), item.getLineTotal()),
                        (a, b) -> new DashboardResponse.TopProduct(a.productId(), a.name(),
                                a.quantity() + b.quantity(), a.revenue().add(b.revenue())));
            }
        }
        return byProduct.values().stream()
                .sorted(Comparator.comparing(DashboardResponse.TopProduct::revenue).reversed())
                .limit(5)
                .toList();
    }
}
