package com.araskos.ecommerce.report;

import com.araskos.ecommerce.common.Csv;
import com.araskos.ecommerce.order.Order;
import com.araskos.ecommerce.order.OrderItem;
import com.araskos.ecommerce.order.OrderRepository;
import com.araskos.ecommerce.order.OrderStatus;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** Sales figures for a date range. Cancelled orders are excluded from revenue. */
@Service
@RequiredArgsConstructor
public class ReportService {

    private static final int TOP_CUSTOMERS = 8;
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("yyyy-MM");

    private final OrderRepository orderRepository;

    /** Every figure is grouped and summed by the database; no order is loaded, however long the range. */
    @Transactional(readOnly = true)
    public SalesReport sales(LocalDate from, LocalDate to) {
        validate(from, to);
        LocalDateTime start = from.atStartOfDay();
        LocalDateTime end = to.plusDays(1).atStartOfDay();
        OrderStatus excluded = OrderStatus.CANCELLED;

        Object[] totals = orderRepository.reportTotals(start, end, excluded).getFirst();
        BigDecimal revenue = totals[0] == null ? BigDecimal.ZERO : (BigDecimal) totals[0];
        int orders = toInt(totals[1]);
        long cancelled = orderRepository.countByStatusBetween(OrderStatus.CANCELLED, start, end);

        int units = 0;
        Map<String, SalesReport.Slice> byCategory = new HashMap<>();
        for (Object[] row : orderRepository.reportByCategory(start, end, excluded)) {
            String category = row[0] != null ? (String) row[0] : "Uncategorised";
            int quantity = toInt(row[2]);
            units += quantity;
            byCategory.merge(category, new SalesReport.Slice(category, (BigDecimal) row[1], quantity), ReportService::add);
        }

        Map<String, SalesReport.Slice> byMonth = new TreeMap<>();
        for (YearMonth m = YearMonth.from(from); !m.isAfter(YearMonth.from(to)); m = m.plusMonths(1)) {
            byMonth.put(m.format(MONTH), new SalesReport.Slice(m.format(MONTH), BigDecimal.ZERO, 0));
        }
        for (Object[] row : orderRepository.reportRevenueByMonth(start, end, excluded)) {
            String month = month(row);
            byMonth.merge(month, new SalesReport.Slice(month, (BigDecimal) row[2], 0), ReportService::add);
        }
        for (Object[] row : orderRepository.reportUnitsByMonth(start, end, excluded)) {
            String month = month(row);
            byMonth.merge(month, new SalesReport.Slice(month, BigDecimal.ZERO, toInt(row[2])), ReportService::addUnits);
        }

        List<SalesReport.CustomerTotal> topCustomers = orderRepository
                .reportTopCustomers(start, end, excluded, PageRequest.of(0, TOP_CUSTOMERS)).stream()
                .map(row -> new SalesReport.CustomerTotal((Long) row[0], row[1] + " " + row[2], (String) row[3],
                        toInt(row[4]), (BigDecimal) row[5]))
                .toList();

        BigDecimal average = orders == 0 ? BigDecimal.ZERO
                : revenue.divide(BigDecimal.valueOf(orders), 2, RoundingMode.HALF_UP);

        return new SalesReport(from, to, revenue, orders, units, average, Math.toIntExact(cancelled),
                byCategory.values().stream().sorted(Comparator.comparing(SalesReport.Slice::revenue).reversed()
                        .thenComparing(SalesReport.Slice::label)).toList(),
                new ArrayList<>(byMonth.values()),
                topCustomers);
    }

    private static String month(Object[] row) {
        return YearMonth.of(toInt(row[0]), toInt(row[1])).format(MONTH);
    }

    private static int toInt(Object value) {
        return value == null ? 0 : Math.toIntExact(((Number) value).longValue());
    }

    // Revenue already counted by the revenue query; only the units are added here
    private static SalesReport.Slice addUnits(SalesReport.Slice a, SalesReport.Slice b) {
        return new SalesReport.Slice(a.label(), a.revenue(), a.units() + b.units());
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
