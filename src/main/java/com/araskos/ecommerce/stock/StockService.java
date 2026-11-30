package com.araskos.ecommerce.stock;

import com.araskos.ecommerce.approval.ApprovalType;
import com.araskos.ecommerce.common.BusinessException;
import com.araskos.ecommerce.security.Actor;
import com.araskos.ecommerce.user.Permission;
import com.araskos.ecommerce.common.ResourceNotFoundException;
import com.araskos.ecommerce.product.Product;
import com.araskos.ecommerce.stock.dto.StockAdjustmentRequest;
import com.araskos.ecommerce.stock.dto.StockMovementResponse;
import com.araskos.ecommerce.stock.dto.StockResponse;
import lombok.RequiredArgsConstructor;
import com.araskos.ecommerce.common.PageResponse;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;

/**
 * The only place where stock quantities change. Every change also writes a StockMovement,
 * so the current quantity can always be explained.
 */
@Service
@RequiredArgsConstructor
public class StockService {

    private final StockRepository stockRepository;
    private final StockMovementRepository movementRepository;
    private final com.araskos.ecommerce.settings.SettingsService settingsService;
    private final com.araskos.ecommerce.approval.ApprovalService approvalService;
    private final com.araskos.ecommerce.audit.AuditService auditService;

    public static final Map<String, String> SORTABLE = Map.of(
            "name", "product.name", "sku", "product.sku", "quantity", "quantity",
            "threshold", "lowStockThreshold", "price", "product.currentPrice");

    /** Sort key for the products furthest below their reorder level first. */
    public static final String URGENCY = "urgency_asc";

    public static final Sort DEFAULT_SORT = Sort.by(Sort.Direction.ASC, "quantity").and(Sort.by(Sort.Direction.ASC, "id"));

    /**
     * One page of stock levels.
     *
     * @param search  part of the product name or SKU
     * @param lowOnly only products at or below their reorder level
     * @param urgency sort by how far below the reorder level a product is (the page's own sort is ignored)
     */
    @Transactional(readOnly = true)
    public PageResponse<StockResponse> search(String search, boolean lowOnly, boolean urgency, Pageable pageable) {
        String term = search == null ? "" : search.trim().toLowerCase(java.util.Locale.ROOT);
        var page = urgency
                ? stockRepository.searchByUrgency(term, lowOnly, PageRequest.of(pageable.getPageNumber(), pageable.getPageSize()))
                : stockRepository.search(term, lowOnly, pageable);
        return PageResponse.of(page, StockResponse::from);
    }

    /** Totals over the stock of every active product, summed by the database. */
    @Transactional(readOnly = true)
    public Summary summary() {
        var totals = stockRepository.totals();
        return new Summary(totals.getProducts(), totals.getUnits() == null ? 0 : totals.getUnits(),
                totals.getLow() == null ? 0 : totals.getLow(), totals.getEmpty() == null ? 0 : totals.getEmpty(),
                totals.getValue() == null ? java.math.BigDecimal.ZERO : totals.getValue());
    }

    public record Summary(long products, long units, long lowStock, long outOfStock, java.math.BigDecimal value) {
    }

    /** Stock changes, newest first, optionally of one product or of products matching a search word. */
    @Transactional(readOnly = true)
    public PageResponse<StockMovementResponse> getMovements(Long productId, String search, Pageable pageable) {
        String term = search == null ? "" : search.trim().toLowerCase(java.util.Locale.ROOT);
        return PageResponse.of(movementRepository.search(productId, term,
                PageRequest.of(pageable.getPageNumber(), pageable.getPageSize())), StockMovementResponse::from);
    }

    /**
     * A manual correction. Small ones happen at once; larger ones (above the owner's threshold) made by
     * staff without approval rights become a request for a manager instead.
     */
    @Transactional
    public AdjustmentResult adjust(StockAdjustmentRequest request) {
        if (request.quantityChange() == 0) {
            throw new IllegalArgumentException("Quantity change cannot be zero");
        }
        Stock stock = findStock(request.productId());
        if (stock.getProduct().isDeleted()) {
            throw new ResourceNotFoundException("Product not found: " + request.productId());
        }
        int threshold = settingsService.approvalRules().stockAdjustmentThreshold();
        if (!Actor.can(Permission.APPROVALS_DECIDE) && Math.abs(request.quantityChange()) > threshold) {
            if (stock.getQuantity() + request.quantityChange() < 0) {
                throw new BusinessException("Not enough stock to remove %d (on hand: %d)".formatted(-request.quantityChange(), stock.getQuantity()));
            }
            var approval = approvalService.submit(ApprovalType.STOCK_ADJUSTMENT, stock.getProduct().getId(),
                    request.quantityChange(), null, "Adjust %s by %+d".formatted(stock.getProduct().getName(), request.quantityChange()),
                    request.reason().trim());
            return new AdjustmentResult(null, approval);
        }
        return new AdjustmentResult(applyAdjustment(stock.getProduct().getId(), request.quantityChange(), request.reason().trim()), null);
    }

    @Transactional
    public StockMovementResponse applyAdjustment(Long productId, int quantityChange, String reason) {
        Stock stock = findStock(productId);
        // An approved request can arrive after the product was removed; never change stock nobody can see
        if (stock.getProduct().isDeleted()) {
            throw new BusinessException("%s was removed after this request was made. Reject the request instead."
                    .formatted(stock.getProduct().getName()));
        }
        StockMovement movement = change(stock, quantityChange, MovementType.ADJUSTMENT, reason);
        auditService.record("stock.adjust", "Product", productId,
                "%s %+d (now %d): %s".formatted(stock.getProduct().getName(), quantityChange, movement.getQuantityAfter(), reason));
        return StockMovementResponse.from(movement);
    }

    public record AdjustmentResult(StockMovementResponse movement, com.araskos.ecommerce.approval.dto.ApprovalResponse approval) {
    }

    @Transactional
    public void createStockFor(Product product, int lowStockThreshold) {
        stockRepository.save(new Stock(product, lowStockThreshold));
    }

    @Transactional
    public void updateThreshold(Long productId, int lowStockThreshold) {
        findStock(productId).setLowStockThreshold(lowStockThreshold);
    }

    @Transactional
    public void increase(Product product, int quantity, MovementType type, String reference) {
        requirePositive(quantity);
        change(findStock(product.getId()), quantity, type, reference);
    }

    @Transactional
    public void decrease(Product product, int quantity, MovementType type, String reference) {
        requirePositive(quantity);
        change(findStock(product.getId()), -quantity, type, reference);
    }

    private StockMovement change(Stock stock, int delta, MovementType type, String reference) {
        int newQuantity = stock.getQuantity() + delta;
        if (newQuantity < 0) {
            throw new BusinessException("Not enough stock for '%s': available %d, requested %d"
                    .formatted(stock.getProduct().getName(), stock.getQuantity(), -delta));
        }
        stock.setQuantity(newQuantity);

        StockMovement movement = new StockMovement();
        movement.setProduct(stock.getProduct());
        movement.setType(type);
        movement.setQuantityChange(delta);
        movement.setQuantityAfter(newQuantity);
        int end = reference == null ? 0 : Math.min(reference.length(), 120);
        if (reference != null && end < reference.length() && end > 0
                && Character.isHighSurrogate(reference.charAt(end - 1)) && Character.isLowSurrogate(reference.charAt(end))) {
            end--;
        }
        movement.setReference(reference == null ? null : reference.substring(0, end));
        return movementRepository.save(movement);
    }

    private Stock findStock(Long productId) {
        return stockRepository.findByProductId(productId)
                .orElseThrow(() -> new ResourceNotFoundException("Stock not found for product: " + productId));
    }

    private void requirePositive(int quantity) {
        if (quantity <= 0) {
            throw new IllegalArgumentException("Quantity must be greater than zero");
        }
    }
}
