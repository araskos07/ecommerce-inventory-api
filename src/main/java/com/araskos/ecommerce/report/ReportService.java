package com.araskos.ecommerce.report;

import com.araskos.ecommerce.common.Csv;
import com.araskos.ecommerce.order.Order;
import com.araskos.ecommerce.order.OrderItem;
import com.araskos.ecommerce.order.OrderRepository;
import com.araskos.ecommerce.order.OrderStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** Sales figures for a date range. Cancelled orders are excluded from revenue. */
@Service
@RequiredArgsConstructor
public class ReportService {

    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("yyyy-MM");

    private final OrderRepository orderRepository;

    @Transactional(readOnly = true)
    public SalesReport sales(LocalDate from, LocalDate to) {
        validate(from, to);
        List<Order> orders = load(from, to);
        long cancelled = orderRepository.findSince(from.atStartOfDay(), OrderStatus.PENDING).stream()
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
                String category = item.getProduct().getCategory() != null
                        ? item.getProduct().getCategory().getName() : "Uncategorised";
                byCategory.merge(category, new SalesReport.Slice(category, item.getLineTotal(), item.getQuantity()), ReportService::add);
            }
            units += orderUnits;
            String month = order.getCreatedAt().format(MONTH);
            byMonth.merge(month, new SalesReport.Slice(month, order.getTotalAmount(), orderUnits), ReportService::add);
            var c = order.getCustomer();
            byCustomer.merge(c.getId(), new SalesReport.CustomerTotal(c.getId(), c.getFullName(), c.getEmail(), 1, order.getTotalAmount()),
                    (a, b) -> new SalesReport.CustomerTotal(a.customerId(), a.name(), a.email(), a.orders() + b.orders(), a.revenue().add(b.revenue())));
        }

        BigDecimal average = orders.isEmpty() ? BigDecimal.ZERO
                : revenue.divide(BigDecimal.valueOf(orders.size()), 2, RoundingMode.HALF_UP);

        return new SalesReport(from, to, revenue, orders.size(), units, average, (int) cancelled,
                byCategory.values().stream().sorted(Comparator.comparing(SalesReport.Slice::revenue).reversed()).toList(),
                new ArrayList<>(byMonth.values()),
                byCustomer.values().stream().sorted(Comparator.comparing(SalesReport.CustomerTotal::revenue).reversed()).limit(8).toList());
    }

    /** One CSV row per order line, ready for Excel or Google Sheets. */
    @Transactional(readOnly = true)
    public String salesCsv(LocalDate from, LocalDate to) {
        validate(from, to);
        StringBuilder csv = new StringBuilder(Csv.row("order_number", "date", "status", "customer", "email",
                "sku", "product", "category", "quantity", "unit_price_eur", "line_total_eur"));
        for (Order order : load(from, to)) {
            for (OrderItem item : order.getItems()) {
                var p = item.getProduct();
                csv.append(Csv.row(order.getOrderNumber(), order.getCreatedAt().toLocalDate(), order.getStatus(),
                        order.getCustomer().getFullName(), order.getCustomer().getEmail(), p.getSku(), p.getName(),
                        p.getCategory() != null ? p.getCategory().getName() : "", item.getQuantity(),
                        item.getUnitPrice(), item.getLineTotal()));
            }
        }
        return csv.toString();
    }

    private List<Order> load(LocalDate from, LocalDate to) {
        return orderRepository.findForReport(from.atStartOfDay(), to.plusDays(1).atStartOfDay(), OrderStatus.CANCELLED);
    }

    private static SalesReport.Slice add(SalesReport.Slice a, SalesReport.Slice b) {
        return new SalesReport.Slice(a.label(), a.revenue().add(b.revenue()), a.units() + b.units());
    }

    private static void validate(LocalDate from, LocalDate to) {
        if (from.isAfter(to)) {
            throw new IllegalArgumentException("The start date must be before the end date");
        }
        if (from.plusYears(2).isBefore(to)) {
            throw new IllegalArgumentException("Reports can cover at most two years");
        }
    }
}
