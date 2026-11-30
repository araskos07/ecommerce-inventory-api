package com.araskos.ecommerce.order;

import com.araskos.ecommerce.address.AddressService;
import com.araskos.ecommerce.approval.ApprovalType;
import com.araskos.ecommerce.common.BusinessException;
import com.araskos.ecommerce.security.Actor;
import com.araskos.ecommerce.user.Permission;
import com.araskos.ecommerce.common.PageResponse;
import com.araskos.ecommerce.common.ResourceNotFoundException;
import com.araskos.ecommerce.order.dto.OrderRequest;
import com.araskos.ecommerce.order.dto.OrderResponse;
import com.araskos.ecommerce.product.Product;
import com.araskos.ecommerce.product.ProductService;
import com.araskos.ecommerce.stock.MovementType;
import com.araskos.ecommerce.stock.StockService;
import com.araskos.ecommerce.user.UserService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class OrderService {

    private final OrderRepository orderRepository;
    private final UserService userService;
    private final AddressService addressService;
    private final ProductService productService;
    private final StockService stockService;
    private final com.araskos.ecommerce.settings.SettingsService settingsService;
    private final com.araskos.ecommerce.approval.ApprovalService approvalService;
    private final com.araskos.ecommerce.approval.ApprovalRequestRepository approvalRepository;
    private final com.araskos.ecommerce.audit.AuditService auditService;
    private final jakarta.persistence.EntityManager entityManager;

    public static final Map<String, String> SORTABLE = Map.of(
            "created", "createdAt", "total", "totalAmount", "number", "orderNumber");

    @Transactional(readOnly = true)
    public PageResponse<OrderResponse> search(OrderStatus status, Long customerId, String search, Pageable pageable) {
        String term = search == null ? "" : search.trim().toLowerCase(java.util.Locale.ROOT);
        return PageResponse.of(orderRepository.search(status, customerId, term, pageable), OrderResponse::from);
    }

    /**
     * Cancel as the current user. Staff without approval rights only create a request for a manager
     * (when the owner's rules say so); managers cancel straight away.
     */
    @Transactional
    public CancelResult requestCancel(Long id, String reason) {
        Order order = findActive(id);
        if (order.getStatus() != OrderStatus.PENDING) {
            throw new BusinessException("Only pending orders can be cancelled");
        }
        if (!Actor.can(Permission.APPROVALS_DECIDE) && settingsService.approvalRules().orderCancelNeedsApproval()) {
            // Bump the order's version, so a completion running at the same time fails instead of leaving a
            // completed order with a cancellation request nobody can approve
            entityManager.lock(order, jakarta.persistence.LockModeType.OPTIMISTIC_FORCE_INCREMENT);
            var approval = approvalService.submit(ApprovalType.ORDER_CANCEL, id, order.getItems().size(), order.getTotalAmount(),
                    "Cancel %s for %s".formatted(order.getOrderNumber(), order.getCustomer().getFullName()),
                    reason == null || reason.isBlank() ? null : reason.trim());
            return new CancelResult(OrderResponse.from(order), approval);
        }
        return new CancelResult(cancel(id), null);
    }

    public record CancelResult(OrderResponse order, com.araskos.ecommerce.approval.dto.ApprovalResponse approval) {
    }

    @Transactional(readOnly = true)
    public OrderResponse getById(Long id) {
        return OrderResponse.from(findActive(id));
    }

    /**
     * Creates the order and takes the items out of stock in one transaction.
     * If any product does not have enough stock, the whole order is rejected.
     */
    @Transactional
    public OrderResponse create(OrderRequest request) {
        Order order = new Order();
        order.setCustomer(userService.findCustomer(request.customerId()));
        if (request.addressId() != null) {
            order.setShippingAddress(addressService.findActive(request.customerId(), request.addressId()));
        }
        order.setNote(request.note());

        // Merge duplicate lines of the same product into one
        Map<Long, Integer> quantities = new LinkedHashMap<>();
        request.items().forEach(i -> quantities.merge(i.productId(), i.quantity(), OrderService::addQuantities));
        quantities.forEach((productId, quantity) -> {
            Product product = productService.findActive(productId);
            order.addItem(new OrderItem(product, quantity));
        });

        orderRepository.save(order);
        order.setOrderNumber("ORD-%06d".formatted(order.getId()));

        order.getItems().forEach(item -> stockService.decrease(
                item.getProduct(), item.getQuantity(), MovementType.SALE, order.getOrderNumber()));
        auditService.record("order.create", "Order", order.getId(),
                "%s for %s, €%s".formatted(order.getOrderNumber(), order.getCustomer().getFullName(), order.getTotalAmount()));
        return OrderResponse.from(order);
    }

    @Transactional
    public OrderResponse complete(Long id) {
        Order order = findActive(id);
        if (order.getStatus() != OrderStatus.PENDING) {
            throw new BusinessException("Only pending orders can be completed");
        }
        if (approvalRepository.existsByTypeAndTargetIdAndStatus(
                com.araskos.ecommerce.approval.ApprovalType.ORDER_CANCEL, id, com.araskos.ecommerce.approval.ApprovalStatus.PENDING)) {
            throw new BusinessException("A cancellation request for this order is waiting for a manager");
        }
        order.setStatus(OrderStatus.COMPLETED);
        auditService.record("order.complete", "Order", id, order.getOrderNumber() + " marked as completed");
        return OrderResponse.from(order);
    }

    /** Cancelling an order returns its items to stock. */
    @Transactional
    public OrderResponse cancel(Long id) {
        Order order = findActive(id);
        if (order.getStatus() != OrderStatus.PENDING) {
            throw new BusinessException("Only pending orders can be cancelled");
        }
        order.setStatus(OrderStatus.CANCELLED);
        order.getItems().forEach(item -> stockService.increase(
                item.getProduct(), item.getQuantity(), MovementType.SALE_CANCEL, order.getOrderNumber()));
        auditService.record("order.cancel", "Order", id, order.getOrderNumber() + " cancelled, stock returned");
        return OrderResponse.from(order);
    }

    // Merged lines must not overflow into a small (and wrong) quantity
    private static int addQuantities(int a, int b) {
        try {
            return Math.addExact(a, b);
        } catch (ArithmeticException tooLarge) {
            throw new IllegalArgumentException("Quantity is too large");
        }
    }

    private Order findActive(Long id) {
        return orderRepository.findActiveWithDetails(id)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found: " + id));
    }
}
