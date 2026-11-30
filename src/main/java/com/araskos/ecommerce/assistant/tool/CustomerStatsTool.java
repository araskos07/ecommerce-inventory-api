package com.araskos.ecommerce.assistant.tool;

import com.araskos.ecommerce.user.CustomerController;
import com.araskos.ecommerce.user.Permission;
import com.araskos.ecommerce.user.dto.UserResponse;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Customers ranked by spending, orders or latest order. Only names and order figures: email, phone and
 * addresses never leave the server.
 */
@Component
public class CustomerStatsTool implements AssistantTool {

    static final int MAX_ROWS = 20;

    private final CustomerController customers;

    public CustomerStatsTool(CustomerController customers) {
        this.customers = customers;
    }

    @Override
    public String name() {
        return "customer_stats";
    }

    @Override
    public String description() {
        return "Customer figures: how many customers there are, how many have ordered, and the top customers by"
                + " amount spent, number of orders or most recent order (names and order figures only, never"
                + " contact details).";
    }

    @Override
    public String schema() {
        return """
                {"type":"object","properties":{"sortBy":{"type":"string","enum":["spent","orders","recent"]},\
                "limit":{"type":"integer","minimum":1,"maximum":20}},"additionalProperties":false}""";
    }

    @Override
    public Permission permission() {
        return Permission.CUSTOMERS_VIEW;
    }

    @Override
    public Object run(ToolArgs args, Caller caller) {
        args.only("sortBy", "limit");
        String sortBy = args.word("sortBy", "spent", "spent", "orders", "recent");
        int limit = args.integer("limit", 1, MAX_ROWS, 10);
        List<UserResponse> all = customers.getAll();
        Map<Long, String> names = all.stream()
                .collect(Collectors.toMap(UserResponse::id, u -> u.fullName() == null ? "" : u.fullName(), (a, b) -> a));
        List<CustomerController.CustomerStats> stats = customers.stats().stream()
                .filter(s -> names.containsKey(s.customerId())).toList();
        Comparator<CustomerController.CustomerStats> order = switch (sortBy) {
            case "orders" -> Comparator.comparingLong(CustomerController.CustomerStats::countedOrders);
            case "recent" -> Comparator.comparing(CustomerController.CustomerStats::lastOrderAt,
                    Comparator.nullsFirst(Comparator.<LocalDateTime>naturalOrder()));
            default -> Comparator.comparing(CustomerController.CustomerStats::spent);
        };
        List<Row> rows = stats.stream().sorted(order.reversed()).limit(limit)
                .map(s -> new Row(Clip.text(names.get(s.customerId())), s.countedOrders(), s.orders() - s.countedOrders(),
                        s.spent(), s.lastOrderAt()))
                .toList();
        return new Result(all.size(), stats.size(), sortBy, rows);
    }

    record Row(String name, long orders, long cancelledOrders, BigDecimal spent, LocalDateTime lastOrderAt) {
    }

    record Result(int customers, int withOrders, String sortedBy, List<Row> top) {
    }
}
