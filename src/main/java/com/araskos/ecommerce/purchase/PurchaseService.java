package com.araskos.ecommerce.purchase;

import com.araskos.ecommerce.common.ResourceNotFoundException;
import com.araskos.ecommerce.product.Product;
import com.araskos.ecommerce.product.ProductService;
import com.araskos.ecommerce.purchase.dto.PurchaseRequest;
import com.araskos.ecommerce.purchase.dto.PurchaseResponse;
import com.araskos.ecommerce.stock.MovementType;
import com.araskos.ecommerce.stock.StockService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;

@Service
@RequiredArgsConstructor
public class PurchaseService {

    private final PurchaseRepository purchaseRepository;
    private final ProductService productService;
    private final StockService stockService;

    @Transactional(readOnly = true)
    public List<PurchaseResponse> getAll() {
        return purchaseRepository.findAllWithItems().stream().map(PurchaseResponse::from).toList();
    }

    @Transactional(readOnly = true)
    public PurchaseResponse getById(Long id) {
        return PurchaseResponse.from(purchaseRepository.findActiveWithItems(id)
                .orElseThrow(() -> new ResourceNotFoundException("Purchase not found: " + id)));
    }

    /**
     * Saves the purchase and increases stock for every line.
     * Everything runs in one transaction: if one line fails, nothing is saved.
     */
    @Transactional
    public PurchaseResponse create(PurchaseRequest request) {
        Purchase purchase = new Purchase();
        purchase.setSupplierName(request.supplierName().trim());
        purchase.setInvoiceNumber(request.invoiceNumber());
        purchase.setPurchaseDate(request.purchaseDate() != null ? request.purchaseDate() : LocalDate.now());
        purchase.setNote(request.note());

        for (PurchaseRequest.Item line : request.items()) {
            Product product = productService.findActive(line.productId());
            purchase.addItem(new PurchaseItem(product, line.quantity(), line.unitCost()));
        }
        purchaseRepository.save(purchase);

        String reference = "Purchase #" + purchase.getId() + " - " + purchase.getSupplierName();
        purchase.getItems().forEach(item ->
                stockService.increase(item.getProduct(), item.getQuantity(), MovementType.PURCHASE, reference));
        return PurchaseResponse.from(purchase);
    }
}
