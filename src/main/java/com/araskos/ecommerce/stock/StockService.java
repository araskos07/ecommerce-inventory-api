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
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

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

    @Transactional(readOnly = true)
    public List<StockResponse> getAll() {
        return stockRepository.findAllActiveWithProduct().stream().map(StockResponse::from).toList();
    }

    @Transactional(readOnly = true)
    public List<StockMovementResponse> getMovements(Long productId) {
        return movementRepository.findLatest(productId).stream().map(StockMovementResponse::from).toList();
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
