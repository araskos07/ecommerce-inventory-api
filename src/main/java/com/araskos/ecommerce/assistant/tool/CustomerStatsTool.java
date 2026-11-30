package com.araskos.ecommerce.assistant.tool;

import com.araskos.ecommerce.user.CustomerController;
import com.araskos.ecommerce.user.Permission;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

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
        // One grouped, sorted and limited query: neither all customers nor all orders are loaded
        CustomerController.TopCustomers top = customers.top(sortBy, limit);
        List<Row> rows = top.top().stream()
                .map(s -> new Row(Clip.text(s.name()), s.countedOrders(), s.orders() - s.countedOrders(), s.spent(),
                        s.lastOrderAt()))
                .toList();
        return new Result(Math.toIntExact(top.customers()), Math.toIntExact(top.withOrders()), sortBy, rows);
    }

    record Row(String name, long orders, long cancelledOrders, BigDecimal spent, LocalDateTime lastOrderAt) {
    }

    record Result(int customers, int withOrders, String sortedBy, List<Row> top) {
    }
}
