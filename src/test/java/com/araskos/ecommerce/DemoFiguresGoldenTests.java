package com.araskos.ecommerce;

import com.araskos.ecommerce.dashboard.DashboardResponse;
import com.araskos.ecommerce.dashboard.DashboardService;
import com.araskos.ecommerce.order.Order;
import com.araskos.ecommerce.order.OrderItem;
import com.araskos.ecommerce.order.OrderStatus;
import com.araskos.ecommerce.order.dto.OrderResponse;
import com.araskos.ecommerce.report.ReportService;
import com.araskos.ecommerce.report.SalesReport;
import com.araskos.ecommerce.stock.Stock;
import com.araskos.ecommerce.stock.dto.StockResponse;
import com.araskos.ecommerce.user.Role;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The dashboard and the sales report on the full demo shop (five months of orders) must give exactly the
 * figures of a plain reference calculation over all loaded orders, the way they were first computed.
 */
@SpringBootTest(properties = {
        "app.demo-data.enabled=true",
        "spring.datasource.url=jdbc:h2:mem:authorization;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1"
})
class DemoFiguresGoldenTests {

    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("yyyy-MM");

    @Autowired private DashboardService dashboard;
    @Autowired private ReportService reports;
    @Autowired private com.araskos.ecommerce.user.CustomerController customerController;
    @Autowired private EntityManager entityManager;
    @Autowired private PlatformTransactionManager transactionManager;

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void dashboardMatchesTheReferenceCalculationForEveryRole() {
        for (Role role : List.of(Role.OWNER, Role.WAREHOUSE, Role.SALES)) {
            signInAs(role);
            DashboardResponse actual = dashboard.getSummary();
            DashboardResponse expected = readOnly(() -> referenceDashboard(role));
            assertThat(actual).as(role.name()).isEqualTo(expected);
        }
    }

    @Test
    void salesReportMatchesTheReferenceCalculation() {
        LocalDate today = LocalDate.now();
        for (LocalDate[] range : List.of(new LocalDate[]{today.minusDays(89), today}, new LocalDate[]{today.minusDays(400), today},
                new LocalDate[]{today.minusDays(30), today.minusDays(10)}, new LocalDate[]{today, today})) {
            SalesReport actual = reports.sales(range[0], range[1]);
            SalesReport expected = readOnly(() -> referenceReport(range[0], range[1]));
            assertThat(actual).as(range[0] + ".." + range[1]).isEqualTo(expected);
        }
    }

    @Test
    void topCustomersMatchTheFullCustomerStatistics() {
        signInAs(Role.OWNER);
        java.util.Set<Long> active = customerController.getAll().stream().map(u -> u.id()).collect(java.util.stream.Collectors.toSet());
        List<com.araskos.ecommerce.user.CustomerController.CustomerStats> stats = customerController.stats().stream()
                .filter(s -> active.contains(s.customerId())).toList();
        Map<String, Comparator<com.araskos.ecommerce.user.CustomerController.CustomerStats>> orders = Map.of(
                "spent", Comparator.comparing(com.araskos.ecommerce.user.CustomerController.CustomerStats::spent),
                "recent", Comparator.comparing(com.araskos.ecommerce.user.CustomerController.CustomerStats::lastOrderAt));
        orders.forEach((sortBy, order) -> {
            var top = customerController.top(sortBy, 20);
            assertThat(top.customers()).isEqualTo(active.size());
            assertThat(top.withOrders()).isEqualTo(stats.size());
            assertThat(top.top()).as(sortBy).extracting(t -> t.customerId() + " " + t.spent() + " " + t.orders() + "/" + t.countedOrders() + " " + t.lastOrderAt())
                    .containsExactlyElementsOf(stats.stream().sorted(order.reversed()).limit(20)
                            .map(s -> s.customerId() + " " + s.spent() + " " + s.orders() + "/" + s.countedOrders() + " " + s.lastOrderAt()).toList());
        });
    }

    // ---- reference calculation: every order loaded and summed in memory ------------------------------------

    private DashboardResponse referenceDashboard(Role role) {
        boolean money = role.can(com.araskos.ecommerce.user.Permission.REPORTS_VIEW);
        boolean contacts = role.can(com.araskos.ecommerce.user.Permission.CUSTOMERS_VIEW);
        LocalDate today = LocalDate.now();
        List<Order> last60Days = entityManager.createQuery(
                        "select o from Order o where o.deletedAt is null and o.status <> :excluded and o.createdAt >= :since", Order.class)
                .setParameter("excluded", OrderStatus.CANCELLED).setParameter("since", today.minusDays(59).atStartOfDay())
                .getResultList();
        LocalDateTime cutoff = today.minusDays(29).atStartOfDay();
        List<Order> last30Days = last60Days.stream().filter(o -> !o.getCreatedAt().isBefore(cutoff)).toList();
        List<Order> previous30Days = last60Days.stream().filter(o -> o.getCreatedAt().isBefore(cutoff)).toList();
        BigDecimal revenue = last30Days.stream().map(Order::getTotalAmount).reduce(BigDecimal.ZERO, BigDecimal::add);

        List<StockResponse> stocks = entityManager.createQuery("select s from Stock s join fetch s.product p left join fetch p.category"
                        + " where p.deletedAt is null order by s.quantity asc", Stock.class).getResultList().stream()
                .map(StockResponse::from).toList();
        BigDecimal inventoryValue = stocks.stream().map(StockResponse::stockValue).reduce(BigDecimal.ZERO, BigDecimal::add);
        List<StockResponse> lowStock = stocks.stream().filter(StockResponse::lowStock).limit(6).toList();

        List<OrderResponse> recentOrders = entityManager.createQuery("""
                        select distinct o from Order o join fetch o.customer left join fetch o.shippingAddress
                        left join fetch o.items i left join fetch i.product
                        where o.deletedAt is null order by o.createdAt desc""", Order.class).getResultList().stream()
                .limit(6).map(OrderResponse::from)
                .map(o -> new OrderResponse(o.id(), o.orderNumber(), o.customerId(), o.customerName(),
                        contacts ? o.customerEmail() : null, contacts ? o.shippingAddress() : null,
                        o.status(), money ? o.totalAmount() : null, contacts ? o.note() : null, o.itemCount(),
                        o.items().stream().map(i -> new OrderResponse.Item(i.productId(), i.productName(), i.sku(),
                                i.quantity(), money ? i.unitPrice() : null, money ? i.lineTotal() : null)).toList(),
                        o.createdAt(), o.updatedAt()))
                .toList();

        long products = entityManager.createQuery("select count(p) from Product p where p.deletedAt is null", Long.class).getSingleResult();
        long customers = entityManager.createQuery("select count(u) from User u where u.deletedAt is null and u.role = :r", Long.class)
                .setParameter("r", Role.CUSTOMER).getSingleResult();
        long orders = entityManager.createQuery("select count(o) from Order o where o.deletedAt is null", Long.class).getSingleResult();

        return new DashboardResponse(products, customers, orders,
                money ? revenue : null,
                money ? previous30Days.stream().map(Order::getTotalAmount).reduce(BigDecimal.ZERO, BigDecimal::add) : null,
                last30Days.size(), previous30Days.size(),
                money ? inventoryValue : null,
                (int) stocks.stream().filter(StockResponse::lowStock).count(),
                money ? dailySales(last30Days, today) : null,
                topProducts(last30Days).stream().map(p -> new DashboardResponse.TopProduct(
                        p.productId(), p.name(), p.quantity(), money ? p.revenue() : null)).toList(),
                lowStock.stream().map(s -> new StockResponse(s.productId(), s.productName(), s.sku(),
                        s.categoryName(), s.quantity(), s.lowStockThreshold(), s.lowStock(),
                        money ? s.unitPrice() : null, money ? s.stockValue() : null, s.updatedAt())).toList(),
                recentOrders);
    }

    private static List<DashboardResponse.DailySales> dailySales(List<Order> orders, LocalDate today) {
        Map<LocalDate, BigDecimal> totals = new TreeMap<>();
        Map<LocalDate, Integer> counts = new HashMap<>();
        for (int i = 13; i >= 0; i--) {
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

    private static List<DashboardResponse.TopProduct> topProducts(List<Order> orders) {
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
                .limit(5).toList();
    }

    private SalesReport referenceReport(LocalDate from, LocalDate to) {
        List<Order> orders = entityManager.createQuery("""
                        select o from Order o join fetch o.customer
                        where o.deletedAt is null and o.status <> :excluded and o.createdAt >= :from and o.createdAt < :to
                        order by o.createdAt""", Order.class)
                .setParameter("excluded", OrderStatus.CANCELLED).setParameter("from", from.atStartOfDay())
                .setParameter("to", to.plusDays(1).atStartOfDay()).getResultList();
        long cancelled = entityManager.createQuery("select o from Order o where o.deletedAt is null and o.createdAt >= :since", Order.class)
                .setParameter("since", from.atStartOfDay()).getResultList().stream()
                .filter(o -> o.getStatus() == OrderStatus.CANCELLED && o.getCreatedAt().isBefore(to.plusDays(1).atStartOfDay()))
                .count();

        BigDecimal revenue = BigDecimal.ZERO;
        int units = 0;
        Map<String, SalesReport.Slice> byCategory = new HashMap<>();
        Map<String, SalesReport.Slice> byMonth = new TreeMap<>();
        Map<Long, SalesReport.CustomerTotal> byCustomer = new HashMap<>();
        for (YearMonth m = YearMonth.from(from); !m.isAfter(YearMonth.from(to)); m = m.plusMonths(1)) {
            byMonth.put(m.format(MONTH), new SalesReport.Slice(m.format(MONTH), BigDecimal.ZERO, 0));
        }
        for (Order order : orders) {
            revenue = revenue.add(order.getTotalAmount());
            int orderUnits = 0;
            for (OrderItem item : order.getItems()) {
                orderUnits += item.getQuantity();
                String category = item.getProduct().getCategory() != null ? item.getProduct().getCategory().getName() : "Uncategorised";
                byCategory.merge(category, new SalesReport.Slice(category, item.getLineTotal(), item.getQuantity()), DemoFiguresGoldenTests::add);
            }
            units += orderUnits;
            String month = order.getCreatedAt().format(MONTH);
            byMonth.merge(month, new SalesReport.Slice(month, order.getTotalAmount(), orderUnits), DemoFiguresGoldenTests::add);
            var c = order.getCustomer();
            byCustomer.merge(c.getId(), new SalesReport.CustomerTotal(c.getId(), c.getFullName(), c.getEmail(), 1, order.getTotalAmount()),
                    (a, b) -> new SalesReport.CustomerTotal(a.customerId(), a.name(), a.email(), a.orders() + b.orders(), a.revenue().add(b.revenue())));
        }
        BigDecimal average = orders.isEmpty() ? BigDecimal.ZERO : revenue.divide(BigDecimal.valueOf(orders.size()), 2, RoundingMode.HALF_UP);
        return new SalesReport(from, to, revenue, orders.size(), units, average, (int) cancelled,
                byCategory.values().stream().sorted(Comparator.comparing(SalesReport.Slice::revenue).reversed()).toList(),
                new ArrayList<>(byMonth.values()),
                byCustomer.values().stream().sorted(Comparator.comparing(SalesReport.CustomerTotal::revenue).reversed()).limit(8).toList());
    }

    private static SalesReport.Slice add(SalesReport.Slice a, SalesReport.Slice b) {
        return new SalesReport.Slice(a.label(), a.revenue().add(b.revenue()), a.units() + b.units());
    }

    private <T> T readOnly(java.util.function.Supplier<T> work) {
        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.setReadOnly(true);
        return tx.execute(status -> work.get());
    }

    private static void signInAs(Role role) {
        Jwt jwt = Jwt.withTokenValue("test").header("alg", "none").subject("1").claim("name", "Golden " + role.label()).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt,
                role.permissions().stream().map(p -> new SimpleGrantedAuthority(p.name())).toList()));
    }
}
