package com.araskos.ecommerce.assistant.tool;

import com.araskos.ecommerce.stock.StockController;
import com.araskos.ecommerce.stock.StockService;
import com.araskos.ecommerce.user.Permission;
import org.springframework.stereotype.Component;

import java.util.List;

/** Products at or below their reorder level, the most urgent first. */
@Component
public class LowStockTool implements AssistantTool {

    static final int MAX_ROWS = 25;

    private final StockController stock;

    public LowStockTool(StockController stock) {
        this.stock = stock;
    }

    @Override
    public String name() {
        return "low_stock";
    }

    @Override
    public String description() {
        return "Products that are low or out of stock (at or below their reorder level), most urgent first, with"
                + " how many are low and how many are out of stock. Use it for questions like what needs"
                + " reordering or what is running out.";
    }

    @Override
    public String schema() {
        return """
                {"type":"object","properties":{"limit":{"type":"integer","minimum":1,"maximum":25,\
                "description":"How many products to list (default 15)"}},"additionalProperties":false}""";
    }

    @Override
    public Permission permission() {
        return Permission.STOCK_VIEW;
    }

    @Override
    public Object run(ToolArgs args, Caller caller) {
        int limit = args.only("limit").integer("limit", 1, MAX_ROWS, 15);
        var page = stock.search(null, true, StockService.URGENCY, 0, limit);
        long out = stock.summary().outOfStock();
        List<Row> rows = page.content().stream().map(s -> new Row(Clip.text(s.productName()), s.sku(),
                Clip.text(s.categoryName()), s.quantity(), s.lowStockThreshold())).toList();
        return new Result(Math.toIntExact(page.totalElements()), out, rows);
    }

    record Row(String product, String sku, String category, int quantity, int reorderLevel) {
    }

    record Result(int lowStock, long outOfStock, List<Row> items) {
    }
}
