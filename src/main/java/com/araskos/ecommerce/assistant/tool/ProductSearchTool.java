package com.araskos.ecommerce.assistant.tool;

import com.araskos.ecommerce.common.PageResponse;
import com.araskos.ecommerce.product.ProductController;
import com.araskos.ecommerce.product.dto.ProductResponse;
import com.araskos.ecommerce.user.Permission;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.List;

/** The product catalogue: name, SKU, category, price and stock. */
@Component
public class ProductSearchTool implements AssistantTool {

    static final int MAX_ROWS = 20;

    private final ProductController products;

    public ProductSearchTool(ProductController products) {
        this.products = products;
    }

    @Override
    public String name() {
        return "product_search";
    }

    @Override
    public String description() {
        return "Searches the product catalogue by name or SKU and returns price, category and stock of at most "
                + MAX_ROWS + " products. Without a query it lists products in the chosen order, for example"
                + " the most expensive ones.";
    }

    @Override
    public String schema() {
        return """
                {"type":"object","properties":{"query":{"type":"string","description":"Part of the name or SKU"},\
                "sort":{"type":"string","enum":["name","price_desc","price_asc","newest"]}},"additionalProperties":false}""";
    }

    @Override
    public Permission permission() {
        return Permission.PRODUCTS_VIEW;
    }

    @Override
    public Object run(ToolArgs args, Caller caller) {
        args.only("query", "sort");
        String query = args.string("query", 100);
        String sort = switch (args.word("sort", "name", "name", "price_desc", "price_asc", "newest")) {
            case "price_desc" -> "price_desc";
            case "price_asc" -> "price_asc";
            case "newest" -> "created_desc";
            default -> "name_asc";
        };
        PageResponse<ProductResponse> page = products.search(query, null, sort, 0, MAX_ROWS);
        List<Row> rows = page.content().stream().map(p -> new Row(p.id(), Clip.text(p.name()), p.sku(),
                Clip.text(p.categoryName()), p.price(), p.stockQuantity(), p.lowStock())).toList();
        return new Result(page.totalElements(), rows.size(), rows);
    }

    record Row(Long id, String name, String sku, String category, BigDecimal price, int stock, boolean lowStock) {
    }

    record Result(long matches, int shown, List<Row> items) {
    }
}
