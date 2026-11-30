package com.araskos.ecommerce.dashboard;

import com.araskos.ecommerce.order.Order;
import com.araskos.ecommerce.order.OrderRepository;
import com.araskos.ecommerce.order.OrderStatus;
import com.araskos.ecommerce.order.dto.OrderResponse;
import com.araskos.ecommerce.product.ProductRepository;
import com.araskos.ecommerce.security.Actor;
import com.araskos.ecommerce.stock.StockRepository;
import com.araskos.ecommerce.stock.dto.StockResponse;
import com.araskos.ecommerce.user.Permission;
import com.araskos.ecommerce.user.Role;
import com.araskos.ecommerce.user.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * The figures on the start page. Every total is summed by the database, so the work stays the same
 * however many orders the shop has; only the handful of rows on screen are loaded.
 */
@Service
@RequiredArgsConstructor
public class DashboardService {

    private static final int CHART_DAYS = 14;
    private static final int RECENT_ORDERS = 6;
    private static final int LOW_STOCK_ROWS = 6;
    private static final int TOP_PRODUCTS = 5;

    private final ProductRepository productRepository;
    private final UserRepository userRepository;
    private final OrderRepository orderRepository;
    private final StockRepository stockRepository;

    @Transactional(readOnly = true)
    public DashboardResponse getSummary() {
        if (!Actor.can(Permission.DASHBOARD_VIEW)) {
            throw new AccessDeniedException("Dashboard permission is required");
        }
        boolean money = Actor.can(Permission.REPORTS_VIEW);
        boolean contacts = Actor.can(Permission.CUSTOMERS_VIEW);
        LocalDate today = LocalDate.now();
        LocalDateTime cutoff = today.minusDays(29).atStartOfDay();
        var windows = orderRepository.windowTotals(today.minusDays(59).atStartOfDay(), cutoff, OrderStatus.CANCELLED);
        var stock = stockRepository.totals();

        List<StockResponse> lowStock = stockRepository.findLow(PageRequest.of(0, LOW_STOCK_ROWS)).stream()
                .map(StockResponse::from)
                .map(s -> new StockResponse(s.productId(), s.productName(), s.sku(), s.categoryName(), s.quantity(),
                        s.lowStockThreshold(), s.lowStock(), money ? s.unitPrice() : null, money ? s.stockValue() : null,
                        s.updatedAt()))
                .toList();

        List<DashboardResponse.TopProduct> topProducts = orderRepository
                .productTotals(cutoff, OrderStatus.CANCELLED, PageRequest.of(0, TOP_PRODUCTS)).stream()
                .map(p -> new DashboardResponse.TopProduct(p.getProductId(), p.getName(), Math.toIntExact(p.getQuantity()),
                        money ? p.getRevenue() : null))
                .toList();

        return new DashboardResponse(
                productRepository.countByDeletedAtIsNull(),
                userRepository.countByRoleAndDeletedAtIsNull(Role.CUSTOMER),
                orderRepository.countByDeletedAtIsNull(),
                money ? orZero(windows.getRecentRevenue()) : null,
                money ? orZero(windows.getEarlierRevenue()) : null,
                count(windows.getRecentOrders()),
                count(windows.getEarlierOrders()),
                money ? orZero(stock.getValue()) : null,
                count(stock.getLow()),
                money ? dailySales(today) : null,
                topProducts,
                lowStock,
                recentOrders(money, contacts));
    }

    private List<DashboardResponse.DailySales> dailySales(LocalDate today) {
        LocalDate first = today.minusDays(CHART_DAYS - 1L);
        Map<LocalDate, OrderRepository.DayTotal> byDay = orderRepository
                .dailyTotals(first.atStartOfDay(), OrderStatus.CANCELLED).stream()
                .collect(Collectors.toMap(OrderRepository.DayTotal::getDay, Function.identity()));
        return IntStream.range(0, CHART_DAYS).mapToObj(first::plusDays)
                .filter(day -> !day.isAfter(today))
                .map(day -> {
                    var total = byDay.get(day);
                    return total == null ? new DashboardResponse.DailySales(day, BigDecimal.ZERO, 0)
                            : new DashboardResponse.DailySales(day, total.getTotal(), Math.toIntExact(total.getOrders()));
                })
                .toList();
    }

    // Loads the details of only the newest few orders, never the whole order table
    private List<OrderResponse> recentOrders(boolean money, boolean contacts) {
        List<Long> ids = orderRepository.findNewestIds(PageRequest.of(0, RECENT_ORDERS));
        if (ids.isEmpty()) {
            return List.of();
        }
        return orderRepository.findAllWithDetailsByIdIn(ids).stream()
                .sorted(Comparator.comparing(Order::getCreatedAt).thenComparing(Order::getId).reversed())
                .map(OrderResponse::from)
                .map(o -> new OrderResponse(o.id(), o.orderNumber(), o.customerId(), o.customerName(),
                        contacts ? o.customerEmail() : null, contacts ? o.shippingAddress() : null,
                        o.status(), money ? o.totalAmount() : null, contacts ? o.note() : null, o.itemCount(),
                        o.items().stream().map(i -> new OrderResponse.Item(i.productId(), i.productName(), i.sku(),
                                i.quantity(), money ? i.unitPrice() : null, money ? i.lineTotal() : null)).toList(),
                        o.createdAt(), o.updatedAt()))
                .toList();
    }

    private static BigDecimal orZero(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

    private static int count(Long value) {
        return value == null ? 0 : Math.toIntExact(value);
    }
}
