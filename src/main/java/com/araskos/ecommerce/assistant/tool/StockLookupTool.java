package com.araskos.ecommerce.assistant.tool;

import com.araskos.ecommerce.stock.StockController;
import com.araskos.ecommerce.stock.dto.StockResponse;
import com.araskos.ecommerce.user.Permission;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.List;

/** Current stock of the products whose name or SKU matches a search word. */
@Component
public class StockLookupTool implements AssistantTool {

    static final int MAX_ROWS = 20;

    private final StockController stock;

    public StockLookupTool(StockController stock) {
        this.stock = stock;
    }

    @Override
    public String name() {
        return "stock_lookup";
    }

    @Override
    public String description() {
        return "Current stock level of products whose name or SKU contains the query. Use it when someone asks"
                + " how many units of a product are in stock or whether a product is low. Returns at most "
                + MAX_ROWS + " products with quantity, reorder level and whether it is low.";
    }

    @Override
    public String schema() {
        return """
                {"type":"object","properties":{"query":{"type":"string","description":"Part of the product name or SKU"}},\
                "required":["query"],"additionalProperties":false}""";
    }

    @Override
    public Permission permission() {
        return Permission.STOCK_VIEW;
    }

    @Override
    public Object run(ToolArgs args, Caller caller) {
        String query = args.only("query").requiredString("query", 100);
        // Only the rows that are shown are loaded; the database counts the rest
        var page = stock.search(query, false, "name_asc", 0, MAX_ROWS);
        List<Row> rows = page.content().stream().map(Row::from).toList();
        return new Result(Math.toIntExact(page.totalElements()), rows.size(), rows);
    }

    record Row(Long productId, String product, String sku, String category, int quantity, int reorderLevel,
               boolean low, BigDecimal unitPrice) {
        static Row from(StockResponse s) {
            return new Row(s.productId(), Clip.text(s.productName()), s.sku(), Clip.text(s.categoryName()),
                    s.quantity(), s.lowStockThreshold(), s.lowStock(), s.unitPrice());
        }
    }

    record Result(int matches, int shown, List<Row> items) {
    }
}
