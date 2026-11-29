package com.araskos.ecommerce.order;

import com.araskos.ecommerce.address.AddressService;
import com.araskos.ecommerce.common.BusinessException;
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

    public static final Map<String, String> SORTABLE = Map.of(
            "created", "createdAt", "total", "totalAmount", "number", "orderNumber");

    @Transactional(readOnly = true)
    public PageResponse<OrderResponse> search(OrderStatus status, String search, Pageable pageable) {
        String term = search == null ? "" : search.trim().toLowerCase();
        return PageResponse.of(orderRepository.search(status, term, pageable), OrderResponse::from);
    }

    @Transactional(readOnly = true)
    public List<OrderResponse> getForCustomer(Long customerId) {
        return orderRepository.findAllForCustomer(customerId).stream().map(OrderResponse::from).toList();
    }

    @Transactional(readOnly = true)
    public OrderResponse getForCustomer(Long customerId, Long orderId) {
        return OrderResponse.from(findOwned(customerId, orderId));
    }

    /** Customers may cancel their own order while it is still pending. */
    @Transactional
    public OrderResponse cancelForCustomer(Long customerId, Long orderId) {
        findOwned(customerId, orderId);
        return cancel(orderId);
    }

    private Order findOwned(Long customerId, Long orderId) {
        Order order = findActive(orderId);
        if (!order.getCustomer().getId().equals(customerId)) {
            // Answer "not found" instead of "forbidden" so order ids of other customers are not revealed
            throw new ResourceNotFoundException("Order not found: " + orderId);
        }
        return order;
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
        order.setCustomer(userService.findActive(request.customerId()));
        if (request.addressId() != null) {
            order.setShippingAddress(addressService.findActive(request.customerId(), request.addressId()));
        }
        order.setNote(request.note());

        // Merge duplicate lines of the same product into one
        Map<Long, Integer> quantities = new LinkedHashMap<>();
        request.items().forEach(i -> quantities.merge(i.productId(), i.quantity(), Integer::sum));
        quantities.forEach((productId, quantity) -> {
            Product product = productService.findActive(productId);
            order.addItem(new OrderItem(product, quantity));
        });

        orderRepository.save(order);
        order.setOrderNumber("ORD-%06d".formatted(order.getId()));

        order.getItems().forEach(item -> stockService.decrease(
                item.getProduct(), item.getQuantity(), MovementType.SALE, order.getOrderNumber()));
        return OrderResponse.from(order);
    }

    @Transactional
    public OrderResponse complete(Long id) {
        Order order = findActive(id);
        if (order.getStatus() != OrderStatus.PENDING) {
            throw new BusinessException("Only pending orders can be completed");
        }
        order.setStatus(OrderStatus.COMPLETED);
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
        return OrderResponse.from(order);
    }

    private Order findActive(Long id) {
        return orderRepository.findActiveWithDetails(id)
                .orElseThrow(() -> new ResourceNotFoundException("Order not found: " + id));
    }
}
