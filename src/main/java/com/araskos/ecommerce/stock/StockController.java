package com.araskos.ecommerce.stock;

import com.araskos.ecommerce.common.ConflictRetry;
import com.araskos.ecommerce.common.PageResponse;
import com.araskos.ecommerce.common.Paging;
import com.araskos.ecommerce.stock.dto.StockAdjustmentRequest;
import com.araskos.ecommerce.stock.dto.StockMovementResponse;
import com.araskos.ecommerce.stock.dto.StockResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@PreAuthorize("hasAuthority('STOCK_VIEW')")
@RequestMapping("/api/stock")
@RequiredArgsConstructor
public class StockController {

    private final StockService stockService;
    private final ConflictRetry conflictRetry;

    /**
     * Paged stock levels, e.g. /api/stock?search=cable&lowOnly=true&sort=quantity_asc&page=0&size=25.
     * sort=urgency_asc puts the products furthest below their reorder level first.
     */
    @GetMapping
    public PageResponse<StockResponse> search(@RequestParam(required = false) String search,
                                              @RequestParam(defaultValue = "false") boolean lowOnly,
                                              @RequestParam(required = false) String sort,
                                              @RequestParam(required = false) Integer page,
                                              @RequestParam(required = false) Integer size) {
        return stockService.search(search, lowOnly, StockService.URGENCY.equals(sort),
                Paging.of(page, size, sort, StockService.SORTABLE, StockService.DEFAULT_SORT));
    }

    /** Products tracked, units on hand, how many are low or empty, and the value at selling price. */
    @GetMapping("/summary")
    public StockService.Summary summary() {
        return stockService.summary();
    }

    /** Paged stock changes, newest first, e.g. /api/stock/movements?productId=7&page=0&size=50 */
    @GetMapping("/movements")
    public PageResponse<StockMovementResponse> getMovements(@RequestParam(required = false) Long productId,
                                                            @RequestParam(required = false) String search,
                                                            @RequestParam(required = false) Integer page,
                                                            @RequestParam(required = false) Integer size) {
        return stockService.getMovements(productId, search, Paging.of(page, size, null, Map.of(), Sort.unsorted()));
    }

    @PreAuthorize("hasAuthority('STOCK_ADJUST')")
    @PostMapping("/adjustments")
    @ResponseStatus(HttpStatus.CREATED)
    public StockService.AdjustmentResult adjust(@Valid @RequestBody StockAdjustmentRequest request) {
        return conflictRetry.run("Stock adjustment", () -> stockService.adjust(request));
    }
}
