package com.araskos.ecommerce.stock;

import com.araskos.ecommerce.common.BusinessException;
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

    @Transactional(readOnly = true)
    public List<StockResponse> getAll() {
        return stockRepository.findAllActiveWithProduct().stream().map(StockResponse::from).toList();
    }

    @Transactional(readOnly = true)
    public List<StockMovementResponse> getMovements(Long productId) {
        return movementRepository.findLatest(productId).stream().map(StockMovementResponse::from).toList();
    }

    @Transactional
    public StockMovementResponse adjust(StockAdjustmentRequest request) {
        if (request.quantityChange() == 0) {
            throw new IllegalArgumentException("Quantity change cannot be zero");
        }
        Stock stock = findStock(request.productId());
        if (stock.getProduct().isDeleted()) {
            throw new ResourceNotFoundException("Product not found: " + request.productId());
        }
        return StockMovementResponse.from(
                change(stock, request.quantityChange(), MovementType.ADJUSTMENT, request.reason().trim()));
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
        movement.setReference(reference);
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
