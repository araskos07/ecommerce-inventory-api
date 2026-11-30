package com.araskos.ecommerce;

import com.araskos.ecommerce.category.CategoryService;
import com.araskos.ecommerce.category.dto.CategoryRequest;
import com.araskos.ecommerce.dashboard.DashboardResponse;
import com.araskos.ecommerce.dashboard.DashboardService;
import com.araskos.ecommerce.order.OrderService;
import com.araskos.ecommerce.order.dto.OrderRequest;
import com.araskos.ecommerce.order.dto.OrderResponse;
import com.araskos.ecommerce.product.ProductService;
import com.araskos.ecommerce.product.dto.ProductRequest;
import com.araskos.ecommerce.report.ReportService;
import com.araskos.ecommerce.report.SalesReport;
import com.araskos.ecommerce.stock.StockService;
import com.araskos.ecommerce.stock.dto.StockResponse;
import com.araskos.ecommerce.user.Role;
import com.araskos.ecommerce.user.UserService;
import com.araskos.ecommerce.user.dto.CreateUserRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Golden figures: a small fixed shop whose dashboard and sales report were written down once, to the cent.
 * Any change to how these figures are computed must reproduce them exactly.
 */
@SpringBootTest(properties = {
        "app.demo-data.enabled=false",
        "spring.datasource.url=jdbc:h2:mem:golden;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "spring.jpa.properties.hibernate.generate_statistics=true"
})
class GoldenFiguresTests {

    private static boolean seeded;

    @Autowired private CategoryService categories;
    @Autowired private ProductService products;
    @Autowired private StockService stock;
    @Autowired private UserService users;
    @Autowired private OrderService orders;
    @Autowired private DashboardService dashboard;
    @Autowired private ReportService reports;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private com.araskos.ecommerce.user.CustomerController customers;
    @Autowired private jakarta.persistence.EntityManagerFactory entityManagerFactory;

    private LocalDate today;

    @BeforeEach
    void seed() {
        today = LocalDate.now();
        SecurityContextHolder.clearContext();
        if (seeded) {
            return;
        }
        long tools = categories.create(new CategoryRequest("Golden Tools", null, null)).id();
        long fasteners = categories.create(new CategoryRequest("Golden Fasteners", null, tools)).id();
        long hammer = product("Golden Hammer", "G-HAM", tools, "19.99", 10, 50);
        long nails = product("Golden Nails", "G-NAI", fasteners, "5.50", 30, 200);
        long lamp = product("Golden Lamp", "G-LAM", null, "120.00", 6, 9);
        long tape = product("Golden Tape", "G-TAP", tools, "0.99", 100, 1000);
        long ann = customer("Ann", "Alpha");
        long ben = customer("Ben", "Beta");
        long cem = customer("Cem", "Gamma");

        // Recent orders, placed relative to today (dashboard windows)
        relative(order(ann, "o1", line(hammer, 2), line(nails, 10)), 0, 9);
        relative(order(ben, "o2", line(lamp, 1)), 0, 8);
        relative(cancel(order(ann, "o3", line(tape, 7))), 3, 10);
        relative(order(cem, "o4", line(hammer, 1), line(lamp, 1)), 13, 11);
        relative(order(ben, "o5", line(nails, 3)), 14, 12);
        relative(order(cem, "o6", line(tape, 33)), 29, 0);
        relative(order(ann, "o7", line(hammer, 5)), 30, 23);
        relative(order(ben, "o8", line(lamp, 2), line(nails, 1)), 45, 15);
        relative(complete(order(cem, "o9", line(hammer, 1))), 59, 0);
        relative(order(ann, "o10", line(tape, 100)), 60, 12);
        long deleted = order(ben, "o11", line(hammer, 3));
        relative(deleted, 7, 9);
        jdbc.update("update orders set deleted_datetime = ? where id = ?", LocalDateTime.now(), deleted);

        // Orders on fixed dates (sales report)
        absolute(order(ann, "r1", line(hammer, 3)), "2025-01-05T10:00:00");
        absolute(order(ben, "r2", line(nails, 4), line(tape, 9)), "2025-01-31T23:59:59");
        absolute(order(cem, "r3", line(lamp, 1)), "2025-02-01T00:00:00");
        absolute(cancel(order(ann, "r4", line(hammer, 1), line(lamp, 1))), "2025-02-14T09:30:00");
        absolute(order(ben, "r5", line(tape, 2)), "2025-03-31T12:00:00");
        absolute(order(cem, "r6", line(nails, 1)), "2025-04-01T00:00:00");
        absolute(order(ann, "r7", line(hammer, 2)), "2024-12-31T23:59:59");
        absolute(complete(order(ben, "r8", line(lamp, 1))), "2025-03-10T16:45:00");
        absolute(cancel(order(cem, "r9", line(tape, 4))), "2024-12-20T08:00:00");

        // A later price change must not alter sold lines, only the stock value
        jdbc.update("update products set current_price = 25.00 where id = ?", hammer);
        seeded = true;
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void dashboardForTheOwnerMatchesTheGoldenFigures() {
        signInAs(Role.OWNER);
        assertThat(render(dashboard.getSummary())).isEqualTo("""
                products=4 customers=3 orders=19
                revenue30=404.14 revenuePrev30=365.44 orders30=5 ordersPrev30=3
                inventory=3027.94 lowStock=1
                day-13 139.99/1
                day-12 0/0
                day-11 0/0
                day-10 0/0
                day-9 0/0
                day-8 0/0
                day-7 0/0
                day-6 0/0
                day-5 0/0
                day-4 0/0
                day-3 0/0
                day-2 0/0
                day-1 0/0
                day-0 214.98/2
                top Golden Lamp x2 = 240.00
                top Golden Nails x13 = 71.50
                top Golden Hammer x3 = 59.97
                top Golden Tape x33 = 32.67
                low Golden Lamp 3/6 low=true price=120.00 value=360.00
                recent Ann Alpha <ann.alpha@golden.test> PENDING 94.98 units=12 note=o1 [Golden Hammer x2 @19.99 = 39.98; Golden Nails x10 @5.50 = 55.00]
                recent Ben Beta <ben.beta@golden.test> PENDING 120.00 units=1 note=o2 [Golden Lamp x1 @120.00 = 120.00]
                recent Ann Alpha <ann.alpha@golden.test> CANCELLED 6.93 units=7 note=o3 [Golden Tape x7 @0.99 = 6.93]
                recent Cem Gamma <cem.gamma@golden.test> PENDING 139.99 units=2 note=o4 [Golden Hammer x1 @19.99 = 19.99; Golden Lamp x1 @120.00 = 120.00]
                recent Ben Beta <ben.beta@golden.test> PENDING 16.50 units=3 note=o5 [Golden Nails x3 @5.50 = 16.50]
                recent Cem Gamma <cem.gamma@golden.test> PENDING 32.67 units=33 note=o6 [Golden Tape x33 @0.99 = 32.67]
                """);
    }

    @Test
    void dashboardLoadsOnlyTheOrdersItShows() {
        signInAs(Role.OWNER);
        var statistics = entityManagerFactory.unwrap(org.hibernate.SessionFactory.class).getStatistics();
        statistics.clear();
        dashboard.getSummary();
        assertThat(statistics.getEntityStatistics(com.araskos.ecommerce.order.Order.class.getName()).getLoadCount()).isEqualTo(6);
        assertThat(statistics.getEntityStatistics(com.araskos.ecommerce.stock.Stock.class.getName()).getLoadCount()).isEqualTo(1);
    }

    @Test
    void topCustomersAreRankedByTheDatabase() {
        signInAs(Role.OWNER);
        var statistics = entityManagerFactory.unwrap(org.hibernate.SessionFactory.class).getStatistics();
        statistics.clear();
        java.util.function.Function<String, String> top = sortBy -> customers.top(sortBy, 10).top().stream()
                .map(c -> "%s %d/%d %s".formatted(c.name(), c.countedOrders(), c.orders(), plain(c.spent())))
                .collect(Collectors.joining(", "));
        assertThat(top.apply("spent")).isEqualTo("Ben Beta 6/6 534.89, Ann Alpha 5/7 393.88, Cem Gamma 5/6 318.15");
        assertThat(top.apply("orders")).isEqualTo("Ben Beta 6/6 534.89, Ann Alpha 5/7 393.88, Cem Gamma 5/6 318.15");
        assertThat(top.apply("recent")).isEqualTo("Ann Alpha 5/7 393.88, Ben Beta 6/6 534.89, Cem Gamma 5/6 318.15");
        assertThat(customers.top("spent", 1).top()).hasSize(1);
        assertThat(customers.top("spent", 1)).extracting(c -> c.customers(), c -> c.withOrders()).containsExactly(3L, 3L);
        assertThat(statistics.getEntityLoadCount()).isZero();
    }

    @Test
    void salesReportLoadsNoOrders() {
        var statistics = entityManagerFactory.unwrap(org.hibernate.SessionFactory.class).getStatistics();
        statistics.clear();
        reports.sales(LocalDate.parse("2025-01-01"), LocalDate.parse("2025-03-31"));
        assertThat(statistics.getEntityLoadCount()).isZero();
    }

    @Test
    void dashboardHidesMoneyAndContactsByPermission() {
        signInAs(Role.WAREHOUSE);
        String warehouse = render(dashboard.getSummary());
        assertThat(warehouse).contains("revenue30=null revenuePrev30=null orders30=5 ordersPrev30=3", "inventory=null lowStock=1",
                "top Golden Lamp x2 = null", "low Golden Lamp 3/6 low=true price=null value=null",
                "recent Ann Alpha <null> PENDING null units=12 note=null [Golden Hammer x2 @null = null; Golden Nails x10 @null = null]")
                .doesNotContain("day-");
        signInAs(Role.SALES);
        String sales = render(dashboard.getSummary());
        assertThat(sales).contains("recent Ann Alpha <ann.alpha@golden.test> PENDING null units=12 note=o1",
                "top Golden Nails x13 = null");
    }

    @Test
    void salesReportMatchesTheGoldenFigures() {
        assertThat(render(reports.sales(LocalDate.parse("2025-01-01"), LocalDate.parse("2025-03-31")))).isEqualTo("""
                2025-01-01..2025-03-31 revenue=332.86 orders=5 units=20 average=66.57 cancelled=1
                category Uncategorised 240.00/2
                category Golden Tools 70.86/14
                category Golden Fasteners 22.00/4
                month 2025-01 90.88/16
                month 2025-02 120.00/1
                month 2025-03 121.98/3
                customer Ben Beta <ben.beta@golden.test> 3 orders 152.89
                customer Cem Gamma <cem.gamma@golden.test> 1 orders 120.00
                customer Ann Alpha <ann.alpha@golden.test> 1 orders 59.97
                """);
        assertThat(render(reports.sales(LocalDate.parse("2025-02-01"), LocalDate.parse("2025-02-28")))).isEqualTo("""
                2025-02-01..2025-02-28 revenue=120.00 orders=1 units=1 average=120.00 cancelled=1
                category Uncategorised 120.00/1
                month 2025-02 120.00/1
                customer Cem Gamma <cem.gamma@golden.test> 1 orders 120.00
                """);
        assertThat(render(reports.sales(LocalDate.parse("2023-01-01"), LocalDate.parse("2023-12-31")))).isEqualTo("""
                2023-01-01..2023-12-31 revenue=0 orders=0 units=0 average=0 cancelled=0
                month 2023-01 0/0
                month 2023-02 0/0
                month 2023-03 0/0
                month 2023-04 0/0
                month 2023-05 0/0
                month 2023-06 0/0
                month 2023-07 0/0
                month 2023-08 0/0
                month 2023-09 0/0
                month 2023-10 0/0
                month 2023-11 0/0
                month 2023-12 0/0
                """);
    }

    // ---- rendering ---------------------------------------------------------------------------------------

    private String render(DashboardResponse d) {
        StringBuilder out = new StringBuilder();
        out.append("products=%d customers=%d orders=%d\n".formatted(d.productCount(), d.customerCount(), d.orderCount()));
        out.append("revenue30=%s revenuePrev30=%s orders30=%d ordersPrev30=%d\n".formatted(plain(d.revenueLast30Days()),
                plain(d.revenuePrevious30Days()), d.ordersLast30Days(), d.ordersPrevious30Days()));
        out.append("inventory=%s lowStock=%d\n".formatted(plain(d.inventoryValue()), d.lowStockCount()));
        if (d.salesLast14Days() != null) {
            for (DashboardResponse.DailySales day : d.salesLast14Days()) {
                out.append("day-%d %s/%d\n".formatted(ChronoUnit.DAYS.between(day.date(), today), plain(day.total()), day.orders()));
            }
        }
        for (DashboardResponse.TopProduct p : d.topProducts()) {
            out.append("top %s x%d = %s\n".formatted(p.name(), p.quantity(), plain(p.revenue())));
        }
        for (StockResponse s : d.lowStockProducts()) {
            out.append("low %s %d/%d low=%s price=%s value=%s\n".formatted(s.productName(), s.quantity(),
                    s.lowStockThreshold(), s.lowStock(), plain(s.unitPrice()), plain(s.stockValue())));
        }
        for (OrderResponse o : d.recentOrders()) {
            out.append("recent %s <%s> %s %s units=%d note=%s [%s]\n".formatted(o.customerName(), o.customerEmail(), o.status(),
                    plain(o.totalAmount()), o.itemCount(), o.note(), o.items().stream()
                            .map(i -> "%s x%d @%s = %s".formatted(i.productName(), i.quantity(), plain(i.unitPrice()), plain(i.lineTotal())))
                            .collect(Collectors.joining("; "))));
        }
        return out.toString();
    }

    private static String render(SalesReport r) {
        StringBuilder out = new StringBuilder();
        out.append("%s..%s revenue=%s orders=%d units=%d average=%s cancelled=%d\n".formatted(r.from(), r.to(),
                plain(r.revenue()), r.orders(), r.unitsSold(), plain(r.averageOrderValue()), r.cancelledOrders()));
        r.byCategory().forEach(s -> out.append("category %s %s/%d\n".formatted(s.label(), plain(s.revenue()), s.units())));
        r.byMonth().forEach(s -> out.append("month %s %s/%d\n".formatted(s.label(), plain(s.revenue()), s.units())));
        r.topCustomers().forEach(c -> out.append("customer %s <%s> %d orders %s\n".formatted(c.name(), c.email(), c.orders(),
                plain(c.revenue()))));
        return out.toString();
    }

    private static String plain(BigDecimal value) {
        return value == null ? "null" : value.toPlainString();
    }

    // ---- data --------------------------------------------------------------------------------------------

    private long product(String name, String sku, Long categoryId, String price, int threshold, int onHand) {
        long id = products.create(new ProductRequest(name, sku, null, categoryId, new BigDecimal(price), threshold)).id();
        stock.applyAdjustment(id, onHand, "Opening stock");
        return id;
    }

    private long customer(String first, String last) {
        String email = (first + "." + last + "@golden.test").toLowerCase(java.util.Locale.ROOT);
        return users.create(new CreateUserRequest(first, last, email, null, "Customer123!", Role.CUSTOMER)).id();
    }

    private static OrderRequest.Item line(long productId, int quantity) {
        return new OrderRequest.Item(productId, quantity);
    }

    private long order(long customerId, String note, OrderRequest.Item... lines) {
        return orders.create(new OrderRequest(customerId, null, note, List.of(lines))).id();
    }

    private long cancel(long orderId) {
        orders.cancel(orderId);
        return orderId;
    }

    private long complete(long orderId) {
        orders.complete(orderId);
        return orderId;
    }

    private void relative(long orderId, int daysAgo, int hour) {
        jdbc.update("update orders set created_datetime = ? where id = ?",
                today.minusDays(daysAgo).atTime(hour, 0), orderId);
    }

    private void absolute(long orderId, String at) {
        jdbc.update("update orders set created_datetime = ? where id = ?", LocalDateTime.parse(at), orderId);
    }

    private static void signInAs(Role role) {
        Jwt jwt = Jwt.withTokenValue("test").header("alg", "none").subject("1").claim("name", "Golden " + role.label()).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt,
                role.permissions().stream().map(p -> new SimpleGrantedAuthority(p.name())).toList()));
    }
}
