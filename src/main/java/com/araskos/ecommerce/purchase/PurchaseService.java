package com.araskos.ecommerce.purchase;

import com.araskos.ecommerce.approval.ApprovalService;
import com.araskos.ecommerce.approval.ApprovalType;
import com.araskos.ecommerce.audit.AuditService;
import com.araskos.ecommerce.common.PageResponse;
import com.araskos.ecommerce.common.ResourceNotFoundException;
import com.araskos.ecommerce.security.Actor;
import com.araskos.ecommerce.settings.ApprovalRules;
import com.araskos.ecommerce.settings.SettingsService;
import com.araskos.ecommerce.user.Permission;
import com.araskos.ecommerce.product.Product;
import com.araskos.ecommerce.product.ProductService;
import com.araskos.ecommerce.purchase.dto.PurchaseRequest;
import com.araskos.ecommerce.purchase.dto.PurchaseResponse;
import com.araskos.ecommerce.stock.MovementType;
import com.araskos.ecommerce.stock.StockService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class PurchaseService {

    private final PurchaseRepository purchaseRepository;
    private final ProductService productService;
    private final StockService stockService;
    private final SettingsService settingsService;
    private final ApprovalService approvalService;
    private final AuditService auditService;
    private final com.araskos.ecommerce.approval.ApprovalWindow approvalWindow;

    public static final Map<String, String> SORTABLE = Map.of(
            "date", "purchaseDate", "total", "totalAmount", "supplier", "supplierName", "status", "status");

    public static final Sort DEFAULT_SORT = Sort.by(Sort.Direction.DESC, "purchaseDate").and(Sort.by(Sort.Direction.DESC, "id"));

    private static final int MAX_SUPPLIERS = 500;

    /**
     * One page of purchases, newest first by default.
     *
     * @param since  only purchases dated on or after this day (null: all)
     * @param search part of the supplier name or invoice number
     */
    @Transactional(readOnly = true)
    public PageResponse<PurchaseResponse> search(PurchaseStatus status, LocalDate since, String search, Pageable pageable) {
        String term = com.araskos.ecommerce.common.SearchTerm.of(search);
        return PageResponse.of(purchaseRepository.search(status, since, term, pageable), PurchaseResponse::from);
    }

    /**
     * Every purchase matching the filter as CSV, one row per purchase, newest first. Read a page at a time,
     * so a long history never sits in memory as entities all at once.
     */
    @Transactional(readOnly = true)
    public String exportCsv(PurchaseStatus status, String search) {
        String term = com.araskos.ecommerce.common.SearchTerm.of(search);
        StringBuilder csv = new StringBuilder(com.araskos.ecommerce.common.Csv.row("date", "supplier", "invoice", "status",
                "units", "total_cost_eur"));
        org.springframework.data.domain.Page<Purchase> page;
        int number = 0;
        do {
            page = purchaseRepository.search(status, null, term, PageRequest.of(number++, EXPORT_PAGE, DEFAULT_SORT));
            for (Purchase p : page.getContent()) {
                csv.append(com.araskos.ecommerce.common.Csv.row(p.getPurchaseDate(), p.getSupplierName(),
                        p.getInvoiceNumber() == null ? "" : p.getInvoiceNumber(), p.getStatus(),
                        p.getItems().stream().mapToInt(PurchaseItem::getQuantity).sum(), p.getTotalAmount()));
            }
        } while (page.hasNext());
        return csv.toString();
    }

    private static final int EXPORT_PAGE = 500;

    public record Total(long count, java.math.BigDecimal amount) {
    }

    public record SupplierTotal(String supplier, long purchases, java.math.BigDecimal amount) {
    }

    /** Count and amount per status, and the top received suppliers, over every purchase since a day. */
    public record Summary(LocalDate since, long purchases, Map<PurchaseStatus, Total> byStatus, List<SupplierTotal> topSuppliers) {
    }

    @Transactional(readOnly = true)
    public Summary summary(LocalDate since, int topSuppliers) {
        Map<PurchaseStatus, Total> byStatus = new java.util.EnumMap<>(PurchaseStatus.class);
        for (PurchaseStatus status : PurchaseStatus.values()) {
            byStatus.put(status, new Total(0, java.math.BigDecimal.ZERO));
        }
        long purchases = 0;
        for (Object[] row : purchaseRepository.totalsByStatus(since)) {
            long count = ((Number) row[1]).longValue();
            purchases += count;
            byStatus.put((PurchaseStatus) row[0], new Total(count, row[2] == null ? java.math.BigDecimal.ZERO : (java.math.BigDecimal) row[2]));
        }
        List<SupplierTotal> suppliers = purchaseRepository.topSuppliers(since, PurchaseStatus.RECEIVED, PageRequest.of(0, topSuppliers))
                .stream().map(row -> new SupplierTotal((String) row[0], ((Number) row[1]).longValue(), (java.math.BigDecimal) row[2]))
                .toList();
        return new Summary(since, purchases, byStatus, suppliers);
    }

    /** Supplier names used so far, for suggestions when receiving goods. */
    @Transactional(readOnly = true)
    public List<String> supplierNames() {
        return purchaseRepository.findSupplierNames(PageRequest.of(0, MAX_SUPPLIERS));
    }

    @Transactional(readOnly = true)
    public PurchaseResponse getById(Long id) {
        return PurchaseResponse.from(purchaseRepository.findActiveWithItems(id)
                .orElseThrow(() -> new ResourceNotFoundException("Purchase not found: " + id)));
    }

    /**
     * Saves the purchase and increases stock for every line.
     * Everything runs in one transaction: if one line fails, nothing is saved.
     * <p>
     * Staff without approval rights need approval above the money limit or above the unit limit for one
     * product. With the 24-hour totals on, their purchases from the same supplier in the last 24 hours
     * (received or still waiting) are added to this one first, so a large delivery cannot be split into
     * several invoices (ADR 0009).
     */
    @Transactional
    public PurchaseResponse create(PurchaseRequest request) {
        Purchase purchase = new Purchase();
        purchase.setSupplierName(request.supplierName().trim());
        purchase.setSupplierKey(com.araskos.ecommerce.approval.ApprovalWindow.supplierKey(purchase.getSupplierName()));
        purchase.setCreatedById(Actor.id());
        purchase.setInvoiceNumber(request.invoiceNumber());
        purchase.setPurchaseDate(request.purchaseDate() != null ? request.purchaseDate() : LocalDate.now());
        purchase.setNote(request.note());

        ApprovalRules rules = settingsService.approvalRules();
        boolean limited = !Actor.can(Permission.APPROVALS_DECIDE);
        boolean cumulative = limited && rules.cumulativeThresholds() && purchase.getCreatedById() != null;
        if (cumulative) {
            // Before anything is read: a parallel purchase by the same person from this supplier waits here
            approvalWindow.lock("purchase", purchase.getCreatedById(), purchase.getSupplierKey());
        }
        for (PurchaseRequest.Item line : request.items()) {
            Product product = productService.findActive(line.productId());
            purchase.addItem(new PurchaseItem(product, line.quantity(), line.unitCost()));
        }
        boolean needsApproval = limited && overLimits(purchase.getTotalAmount(), unitsPerProduct(purchase), rules);
        String totals = null;
        if (cumulative && !needsApproval) {
            var since = approvalWindow.start();
            BigDecimal amount = purchase.getTotalAmount()
                    .add(purchaseRepository.totalSince(purchase.getCreatedById(), purchase.getSupplierKey(), since));
            Map<Long, Long> units = new java.util.HashMap<>(unitsPerProduct(purchase));
            for (Object[] row : purchaseRepository.unitsSince(purchase.getCreatedById(), purchase.getSupplierKey(), since)) {
                units.merge((Long) row[0], ((Number) row[1]).longValue(), Long::sum);
            }
            needsApproval = overLimits(amount, units, rules);
            if (needsApproval) {
                totals = " (24-hour total from this supplier: €%s, %d units of one product)"
                        .formatted(amount.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString(), largest(units));
            }
        }
        purchase.setStatus(needsApproval ? PurchaseStatus.PENDING_APPROVAL : PurchaseStatus.RECEIVED);
        purchaseRepository.save(purchase);

        if (needsApproval) {
            auditService.record("purchase.create", "Purchase", purchase.getId(),
                    "Purchase from %s for €%s sent for approval".formatted(purchase.getSupplierName(), purchase.getTotalAmount()));
            approvalService.submit(ApprovalType.PURCHASE, purchase.getId(), purchase.getItems().stream().mapToInt(PurchaseItem::getQuantity).sum(),
                    purchase.getTotalAmount(), "Purchase #%d from %s, %d line(s)".formatted(purchase.getId(),
                            purchase.getSupplierName(), purchase.getItems().size()) + (totals == null ? "" : totals), request.note());
        } else {
            addToStock(purchase);
            auditService.record("purchase.create", "Purchase", purchase.getId(),
                    "Received goods from %s for €%s".formatted(purchase.getSupplierName(), purchase.getTotalAmount()));
        }
        return PurchaseResponse.from(purchase);
    }

    private static boolean overLimits(BigDecimal amount, Map<Long, Long> unitsPerProduct, ApprovalRules rules) {
        return amount.compareTo(rules.purchaseThreshold()) > 0 || largest(unitsPerProduct) > rules.stockAdjustmentThreshold();
    }

    /** Called when a manager approves a pending purchase: now the goods go into stock. */
    @Transactional
    public void receive(Long purchaseId) {
        Purchase purchase = findPending(purchaseId);
        // A product may have been removed while the purchase waited; never add stock nobody can see
        purchase.getItems().stream().map(PurchaseItem::getProduct).filter(Product::isDeleted).findFirst().ifPresent(p -> {
            throw new com.araskos.ecommerce.common.BusinessException(
                    "%s was removed after this purchase was made. Reject the request instead.".formatted(p.getName()));
        });
        purchase.setStatus(PurchaseStatus.RECEIVED);
        addToStock(purchase);
    }

    @Transactional
    public void reject(Long purchaseId) {
        findPending(purchaseId).setStatus(PurchaseStatus.REJECTED);
    }

    private Purchase findPending(Long id) {
        Purchase purchase = purchaseRepository.findActiveWithItems(id)
                .orElseThrow(() -> new ResourceNotFoundException("Purchase not found: " + id));
        if (purchase.getStatus() != PurchaseStatus.PENDING_APPROVAL) {
            throw new com.araskos.ecommerce.common.BusinessException("This purchase is not waiting for approval");
        }
        return purchase;
    }

    // Lines for the same product are added up, so splitting a large quantity into lines cannot avoid approval
    private static Map<Long, Long> unitsPerProduct(Purchase purchase) {
        return purchase.getItems().stream()
                .collect(java.util.stream.Collectors.groupingBy(item -> item.getProduct().getId(),
                        java.util.stream.Collectors.summingLong(PurchaseItem::getQuantity)));
    }

    private static long largest(Map<Long, Long> unitsPerProduct) {
        return unitsPerProduct.values().stream().mapToLong(Long::longValue).max().orElse(0);
    }

    private void addToStock(Purchase purchase) {
        String reference = "Purchase #" + purchase.getId() + " - " + purchase.getSupplierName();
        purchase.getItems().forEach(item ->
                stockService.increase(item.getProduct(), item.getQuantity(), MovementType.PURCHASE, reference));
    }
}
