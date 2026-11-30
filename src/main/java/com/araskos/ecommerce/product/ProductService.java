package com.araskos.ecommerce.product;

import com.araskos.ecommerce.category.Category;
import com.araskos.ecommerce.category.CategoryRepository;
import com.araskos.ecommerce.common.Csv;
import com.araskos.ecommerce.common.DuplicateResourceException;
import com.araskos.ecommerce.common.PageResponse;
import com.araskos.ecommerce.common.ResourceNotFoundException;
import com.araskos.ecommerce.product.dto.PriceHistoryResponse;
import com.araskos.ecommerce.product.dto.ProductRequest;
import com.araskos.ecommerce.product.dto.ProductResponse;
import com.araskos.ecommerce.stock.Stock;
import com.araskos.ecommerce.stock.StockRepository;
import com.araskos.ecommerce.stock.StockService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class ProductService {

    private static final int DEFAULT_LOW_STOCK_THRESHOLD = 5;

    private final ProductRepository productRepository;
    private final ProductPriceRepository priceRepository;
    private final CategoryRepository categoryRepository;
    private final StockRepository stockRepository;
    private final StockService stockService;
    private final com.araskos.ecommerce.audit.AuditService auditService;

    public static final Map<String, String> SORTABLE = Map.of(
            "name", "name", "price", "currentPrice", "created", "createdAt", "sku", "sku");

    @Transactional(readOnly = true)
    public PageResponse<ProductResponse> search(String search, Long categoryId, Pageable pageable) {
        String term = search == null ? "" : search.trim().toLowerCase(java.util.Locale.ROOT);
        Page<Product> page = productRepository.search(term, categoryId, pageable);
        Map<Long, Stock> stocks = stocksOf(page.getContent());
        return PageResponse.of(page, p -> ProductResponse.from(p, stocks.get(p.getId())));
    }

    /** Products with their stock, in a single query each (no N+1). */
    public Map<Long, Stock> stocksOf(List<Product> products) {
        if (products.isEmpty()) {
            return Map.of();
        }
        return stockRepository.findAllByProductIdIn(products.stream().map(Product::getId).toList()).stream()
                .collect(Collectors.toMap(s -> s.getProduct().getId(), Function.identity()));
    }

    @Transactional(readOnly = true)
    public String exportCsv() {
        List<Product> products = productRepository.findAllActive();
        Map<Long, Stock> stocks = stocksOf(products);
        StringBuilder csv = new StringBuilder(Csv.row("id", "sku", "name", "category", "price_eur",
                "stock", "reorder_level", "stock_value_eur"));
        for (Product p : products) {
            Stock s = stocks.get(p.getId());
            int qty = s != null ? s.getQuantity() : 0;
            csv.append(Csv.row(p.getId(), p.getSku(), p.getName(),
                    p.getCategory() != null ? p.getCategory().getName() : "",
                    p.getCurrentPrice(), qty, s != null ? s.getLowStockThreshold() : 0,
                    p.getCurrentPrice().multiply(java.math.BigDecimal.valueOf(qty))));
        }
        return csv.toString();
    }

    @Transactional
    public ProductResponse setImage(Long id, String imageUrl) {
        Product product = findActive(id);
        product.setImageUrl(imageUrl);
        auditService.record(imageUrl == null ? "product.image.remove" : "product.image.set", "Product", id,
                imageUrl == null ? "Removed product image" : "Set product image");
        return toResponse(product);
    }

    @Transactional(readOnly = true)
    public ProductResponse getById(Long id) {
        return toResponse(findActive(id));
    }

    @Transactional(readOnly = true)
    public List<PriceHistoryResponse> getPriceHistory(Long id) {
        findActive(id);
        return priceRepository.findAllByProductIdOrderByValidFromDesc(id).stream()
                .map(PriceHistoryResponse::from)
                .toList();
    }

    @Transactional
    public ProductResponse create(ProductRequest request) {
        String sku = request.sku().trim().toUpperCase(java.util.Locale.ROOT);
        if (productRepository.existsBySkuIgnoreCaseAndDeletedAtIsNull(sku)) {
            throw new DuplicateResourceException("SKU already exists: " + sku);
        }
        Product product = new Product();
        product.setSku(sku);
        applyDetails(product, request);
        product.setCurrentPrice(request.price());
        productRepository.save(product);

        priceRepository.save(new ProductPrice(product, request.price()));
        stockService.createStockFor(product, thresholdOf(request));
        auditService.record("product.create", "Product", product.getId(), "%s (%s) at €%s".formatted(product.getName(), sku, request.price()));
        return toResponse(product);
    }

    @Transactional
    public ProductResponse update(Long id, ProductRequest request) {
        Product product = findActive(id);
        String sku = request.sku().trim().toUpperCase(java.util.Locale.ROOT);
        if (!sku.equalsIgnoreCase(product.getSku()) && productRepository.existsBySkuIgnoreCaseAndDeletedAtIsNull(sku)) {
            throw new DuplicateResourceException("SKU already exists: " + sku);
        }
        product.setSku(sku);
        applyDetails(product, request);

        // Only write a new price-history row when the price really changed
        if (product.getCurrentPrice().compareTo(request.price()) != 0) {
            auditService.record("product.price", "Product", id, "%s: €%s to €%s".formatted(product.getName(), product.getCurrentPrice(), request.price()));
            product.setCurrentPrice(request.price());
            priceRepository.save(new ProductPrice(product, request.price()));
        }
        if (request.lowStockThreshold() != null) {
            stockService.updateThreshold(id, request.lowStockThreshold());
        }
        auditService.record("product.update", "Product", id, "Updated " + product.getName() + " (" + product.getSku() + ")");
        return toResponse(product);
    }

    @Transactional
    public void delete(Long id) {
        Product product = findActive(id);
        product.markDeleted();
        auditService.record("product.delete", "Product", id, "Removed " + product.getName() + " (" + product.getSku() + ")");
    }

    public Product findActive(Long id) {
        return productRepository.findByIdAndDeletedAtIsNull(id)
                .orElseThrow(() -> new ResourceNotFoundException("Product not found: " + id));
    }

    private ProductResponse toResponse(Product product) {
        return ProductResponse.from(product, stockRepository.findByProductId(product.getId()).orElse(null));
    }

    private void applyDetails(Product product, ProductRequest request) {
        product.setName(request.name().trim());
        product.setDescription(request.description());
        product.setCategory(request.categoryId() != null ? findCategory(request.categoryId()) : null);
    }

    private Category findCategory(Long id) {
        return categoryRepository.findByIdAndDeletedAtIsNull(id)
                .orElseThrow(() -> new ResourceNotFoundException("Category not found: " + id));
    }

    private int thresholdOf(ProductRequest request) {
        return request.lowStockThreshold() != null ? request.lowStockThreshold() : DEFAULT_LOW_STOCK_THRESHOLD;
    }
}
