package com.araskos.ecommerce.purchase;

import com.araskos.ecommerce.common.ConflictRetry;
import com.araskos.ecommerce.common.PageResponse;
import com.araskos.ecommerce.common.Paging;
import com.araskos.ecommerce.purchase.dto.PurchaseRequest;
import com.araskos.ecommerce.purchase.dto.PurchaseResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;

@RestController
@PreAuthorize("hasAuthority('PURCHASES_VIEW')")
@RequestMapping("/api/purchases")
@RequiredArgsConstructor
public class PurchaseController {

    private final PurchaseService purchaseService;
    private final ConflictRetry conflictRetry;

    /** Paged list, e.g. /api/purchases?status=RECEIVED&search=acme&since=2026-01-01&sort=total_desc&page=0&size=25 */
    @GetMapping
    public PageResponse<PurchaseResponse> search(@RequestParam(required = false) PurchaseStatus status,
                                                 @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate since,
                                                 @RequestParam(required = false) String search,
                                                 @RequestParam(required = false) String sort,
                                                 @RequestParam(required = false) Integer page,
                                                 @RequestParam(required = false) Integer size) {
        return purchaseService.search(status, since, search,
                Paging.of(page, size, sort, PurchaseService.SORTABLE, PurchaseService.DEFAULT_SORT));
    }

    /** Counts and amounts per status and the top suppliers, summed by the database, e.g. /api/purchases/summary?since=2026-01-01 */
    @GetMapping("/summary")
    public PurchaseService.Summary summary(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate since,
                                           @RequestParam(defaultValue = "5") int top) {
        return purchaseService.summary(since, Math.clamp(top, 1, 50));
    }

    /** Every purchase matching the filter, e.g. /api/purchases/export.csv?status=RECEIVED&search=acme */
    @GetMapping(value = "/export.csv", produces = "text/csv")
    public org.springframework.http.ResponseEntity<String> exportCsv(@RequestParam(required = false) PurchaseStatus status,
                                                                     @RequestParam(required = false) String search) {
        return org.springframework.http.ResponseEntity.ok()
                .header(org.springframework.http.HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"purchases.csv\"")
                .contentType(new org.springframework.http.MediaType("text", "csv"))
                .body(purchaseService.exportCsv(status, search));
    }

    @GetMapping("/suppliers")
    public List<String> supplierNames() {
        return purchaseService.supplierNames();
    }

    @GetMapping("/{id}")
    public PurchaseResponse getById(@PathVariable Long id) {
        return purchaseService.getById(id);
    }

    @PreAuthorize("hasAuthority('PURCHASES_CREATE')")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public PurchaseResponse create(@Valid @RequestBody PurchaseRequest request) {
        return conflictRetry.run("Purchase", () -> purchaseService.create(request));
    }
}
