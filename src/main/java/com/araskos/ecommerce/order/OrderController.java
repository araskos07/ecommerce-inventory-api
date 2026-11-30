package com.araskos.ecommerce.order;

import com.araskos.ecommerce.common.ConflictRetry;
import com.araskos.ecommerce.common.PageResponse;
import com.araskos.ecommerce.common.Paging;
import com.araskos.ecommerce.order.dto.OrderRequest;
import com.araskos.ecommerce.order.dto.OrderResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@io.swagger.v3.oas.annotations.tags.Tag(name = "Order")
@RestController
@PreAuthorize("hasAuthority('ORDERS_VIEW')")
@RequestMapping("/api/orders")
@RequiredArgsConstructor
public class OrderController {

    private final OrderService orderService;
    private final ConflictRetry conflictRetry;

    /** Paged list, e.g. /api/orders?status=PENDING&search=anna&sort=total_desc&page=0&size=20 */
    @io.swagger.v3.oas.annotations.Operation(summary = "Search orders")
    @GetMapping
    public PageResponse<OrderResponse> search(@RequestParam(required = false) OrderStatus status,
                                              @RequestParam(required = false) Long customerId,
                                              @RequestParam(required = false) String search,
                                              @RequestParam(required = false) String sort,
                                              @RequestParam(required = false) Integer page,
                                              @RequestParam(required = false) Integer size) {
        return orderService.search(status, customerId, search,
                Paging.of(page, size, sort, OrderService.SORTABLE, Sort.by(Sort.Direction.DESC, "createdAt")));
    }

    @io.swagger.v3.oas.annotations.Operation(summary = "Get an order")
    @GetMapping("/{id}")
    public OrderResponse getById(@PathVariable Long id) {
        return orderService.getById(id);
    }

    @PreAuthorize("hasAuthority('ORDERS_CREATE')")
    @io.swagger.v3.oas.annotations.Operation(summary = "Create an order")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public OrderResponse create(@Valid @RequestBody OrderRequest request) {
        return conflictRetry.run("Order", () -> orderService.create(request));
    }

    @PreAuthorize("hasAuthority('ORDERS_FULFIL')")
    @io.swagger.v3.oas.annotations.Operation(summary = "Complete an order and record the sale")
    @PostMapping("/{id}/complete")
    public OrderResponse complete(@PathVariable Long id) {
        return orderService.complete(id);
    }

    /** Cancels at once for managers; for other staff it may create an approval request instead. */
    @io.swagger.v3.oas.annotations.Operation(summary = "Request cancellation of an order")
    @PostMapping("/{id}/cancel")
    @PreAuthorize("hasAuthority('ORDERS_CANCEL')")
    public OrderService.CancelResult cancel(@PathVariable Long id, @Valid @RequestBody(required = false) CancelRequest request) {
        return orderService.requestCancel(id, request != null ? request.reason() : null);
    }

    public record CancelRequest(@jakarta.validation.constraints.Size(max = 300) String reason) {
    }
}
