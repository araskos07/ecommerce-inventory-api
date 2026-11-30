package com.araskos.ecommerce.assistant.tool;

import com.araskos.ecommerce.common.PageResponse;
import com.araskos.ecommerce.order.OrderController;
import com.araskos.ecommerce.order.OrderStatus;
import com.araskos.ecommerce.order.dto.OrderResponse;
import com.araskos.ecommerce.user.Permission;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One order with its lines, or a summary of orders (counts per status and the latest matches). Customer
 * email and shipping address are never included.
 */
@Component
public class OrderLookupTool implements AssistantTool {

    static final int MAX_ROWS = 15;
    static final int MAX_LINES = 30;

    private final OrderController orders;

    public OrderLookupTool(OrderController orders) {
        this.orders = orders;
    }

    @Override
    public String name() {
        return "order_lookup";
    }

    @Override
    public String description() {
        return "Looks up orders. With orderNumber (like ORD-1042) it returns that order with its lines. Otherwise"
                + " it returns how many orders there are per status (PENDING means waiting to ship) and the "
                + MAX_ROWS + " newest orders matching status and search (customer name or order number).";
    }

    @Override
    public String schema() {
        return """
                {"type":"object","properties":{"orderNumber":{"type":"string"},\
                "status":{"type":"string","enum":["PENDING","COMPLETED","CANCELLED"]},\
                "search":{"type":"string","description":"Customer name or part of an order number"}},\
                "additionalProperties":false}""";
    }

    @Override
    public Permission permission() {
        return Permission.ORDERS_VIEW;
    }

    @Override
    public Object run(ToolArgs args, Caller caller) {
        args.only("orderNumber", "status", "search");
        String number = args.string("orderNumber", 40);
        if (number != null) {
            Object found = orders.search(null, null, number, null, 0, 5).content().stream()
                    .filter(o -> o.orderNumber().equalsIgnoreCase(number))
                    .findFirst()
                    .map(Detail::from)
                    .orElse(null);
            return found != null ? found : Map.of("found", false, "orderNumber", Clip.text(number, 40));
        }
        OrderStatus status = args.choice("status", OrderStatus.class);
        String search = args.string("search", 100);
        Map<String, Long> counts = new LinkedHashMap<>();
        for (OrderStatus s : OrderStatus.values()) {
            counts.put(s.name(), orders.search(s, null, search, null, 0, 1).totalElements());
        }
        PageResponse<OrderResponse> page = orders.search(status, null, search, "created_desc", 0, MAX_ROWS);
        return new Summary(counts, page.totalElements(), page.content().stream().map(Row::from).toList());
    }

    record Row(String orderNumber, String customer, OrderStatus status, BigDecimal total, int items,
               LocalDateTime createdAt) {
        static Row from(OrderResponse o) {
            return new Row(o.orderNumber(), Clip.text(o.customerName()), o.status(), o.totalAmount(), o.itemCount(),
                    o.createdAt());
        }
    }

    record Summary(Map<String, Long> countsByStatus, long matches, List<Row> newest) {
    }

    record Line(String product, String sku, int quantity, BigDecimal unitPrice, BigDecimal lineTotal) {
    }

    record Detail(boolean found, String orderNumber, String customer, OrderStatus status, BigDecimal total,
                  int items, String note, LocalDateTime createdAt, LocalDateTime updatedAt, List<Line> lines) {
        static Detail from(OrderResponse o) {
            return new Detail(true, o.orderNumber(), Clip.text(o.customerName()), o.status(), o.totalAmount(),
                    o.itemCount(), Clip.text(o.note()), o.createdAt(), o.updatedAt(),
                    o.items().stream().limit(MAX_LINES).map(i -> new Line(Clip.text(i.productName()), i.sku(),
                            i.quantity(), i.unitPrice(), i.lineTotal())).toList());
        }
    }
}
