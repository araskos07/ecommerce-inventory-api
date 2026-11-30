package com.araskos.ecommerce.assistant.tool;

import com.araskos.ecommerce.report.ReportController;
import com.araskos.ecommerce.report.SalesReport;
import com.araskos.ecommerce.user.Permission;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;

/** Revenue, order counts and best customers for a date range, as on the reports page (without emails). */
@Component
public class SalesReportTool implements AssistantTool {

    static final int MAX_DAYS = 366;

    private final ReportController reports;

    public SalesReportTool(ReportController reports) {
        this.reports = reports;
    }

    @Override
    public String name() {
        return "sales_report";
    }

    @Override
    public String description() {
        return "Sales figures for a date range (at most 366 days, default the last 90 days): revenue, orders,"
                + " units sold, average order value, cancelled orders, revenue per category and per month, and the"
                + " top customers by revenue. Use it for questions about sales, revenue or best customers.";
    }

    @Override
    public String schema() {
        return """
                {"type":"object","properties":{"from":{"type":"string","description":"First day, YYYY-MM-DD"},\
                "to":{"type":"string","description":"Last day, YYYY-MM-DD"}},"additionalProperties":false}""";
    }

    @Override
    public Permission permission() {
        return Permission.REPORTS_VIEW;
    }

    @Override
    public Object run(ToolArgs args, Caller caller) {
        args.only("from", "to");
        LocalDate to = args.date("to");
        LocalDate from = args.date("from");
        LocalDate end = to != null ? to : LocalDate.now();
        LocalDate start = from != null ? from : end.minusDays(89);
        if (start.isAfter(end)) {
            throw new ToolArgumentException("from must not be after to");
        }
        if (ChronoUnit.DAYS.between(start, end) >= MAX_DAYS) {
            throw new ToolArgumentException("The range can be at most " + MAX_DAYS + " days");
        }
        SalesReport r = reports.sales(start, end);
        return new Result(r.from(), r.to(), r.revenue(), r.orders(), r.unitsSold(), r.averageOrderValue(),
                r.cancelledOrders(),
                r.byCategory().stream().limit(15).map(s -> new Slice(Clip.text(s.label()), s.revenue(), s.units())).toList(),
                r.byMonth().stream().limit(13).map(s -> new Slice(s.label(), s.revenue(), s.units())).toList(),
                r.topCustomers().stream().limit(10).map(c -> new Customer(Clip.text(c.name()), c.orders(), c.revenue())).toList());
    }

    record Slice(String label, BigDecimal revenue, int units) {
    }

    record Customer(String name, int orders, BigDecimal revenue) {
    }

    record Result(LocalDate from, LocalDate to, BigDecimal revenue, int orders, int unitsSold,
                  BigDecimal averageOrderValue, int cancelledOrders, List<Slice> byCategory, List<Slice> byMonth,
                  List<Customer> topCustomers) {
    }
}
