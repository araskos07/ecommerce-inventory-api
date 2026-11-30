package com.araskos.ecommerce.assistant.tool;

import com.araskos.ecommerce.stock.StockController;
import com.araskos.ecommerce.stock.dto.StockResponse;
import com.araskos.ecommerce.user.Permission;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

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
        String query = args.only("query").requiredString("query", 100).toLowerCase(Locale.ROOT);
        List<StockResponse> matches = stock.getAll().stream()
                .filter(s -> contains(s.productName(), query) || contains(s.sku(), query))
                .sorted(Comparator.comparing(StockResponse::productName, String.CASE_INSENSITIVE_ORDER))
                .toList();
        List<Row> rows = matches.stream().limit(MAX_ROWS).map(Row::from).toList();
        return new Result(matches.size(), rows.size(), rows);
    }

    static boolean contains(String value, String query) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(query);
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
