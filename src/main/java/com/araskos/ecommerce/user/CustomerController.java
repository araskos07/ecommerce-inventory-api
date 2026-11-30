package com.araskos.ecommerce.user;

import com.araskos.ecommerce.order.OrderRepository;
import com.araskos.ecommerce.order.OrderStatus;
import com.araskos.ecommerce.user.dto.CreateUserRequest;
import com.araskos.ecommerce.user.dto.UpdateUserRequest;
import com.araskos.ecommerce.user.dto.UserResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/** The shop's customers. Staff accounts are managed separately under /api/staff by the owner. */
@io.swagger.v3.oas.annotations.tags.Tag(name = "Customers")
@RestController
@RequestMapping("/api/customers")
@PreAuthorize("hasAuthority('CUSTOMERS_VIEW')")
@RequiredArgsConstructor
public class CustomerController {

    private final UserService userService;
    private final OrderRepository orderRepository;

    // orders counts every order; countedOrders only those that count towards spent (not cancelled)
    public record CustomerStats(Long customerId, long orders, BigDecimal spent, LocalDateTime lastOrderAt, long countedOrders) {
    }

    @io.swagger.v3.oas.annotations.Operation(summary = "List customers")
    @GetMapping
    public List<UserResponse> getAll() {
        return userService.getAll(Role.CUSTOMER);
    }

    /** Order count, lifetime value and last order per customer, for the customer list. One grouped query. */
    @io.swagger.v3.oas.annotations.Operation(summary = "Get customer order totals")
    @GetMapping("/stats")
    public List<CustomerStats> stats() {
        return orderRepository.customerStats(OrderStatus.CANCELLED).stream()
                .map(s -> new CustomerStats(s.getCustomerId(), s.getOrders(),
                        s.getSpent() == null ? BigDecimal.ZERO : s.getSpent(), s.getLastOrderAt(),
                        s.getCountedOrders() == null ? 0 : s.getCountedOrders()))
                .toList();
    }

    public record TopCustomer(Long customerId, String name, long orders, BigDecimal spent, LocalDateTime lastOrderAt,
                              long countedOrders) {
    }

    public record TopCustomers(long customers, long withOrders, String sortedBy, List<TopCustomer> top) {
    }

    /**
     * The first customers by amount spent, number of orders or latest order, e.g. /api/customers/top?sortBy=orders&limit=10.
     * Sorted, counted and cut to size by the database.
     */
    @io.swagger.v3.oas.annotations.Operation(summary = "List top customers")
    @GetMapping("/top")
    public TopCustomers top(@RequestParam(defaultValue = "spent") String sortBy, @RequestParam(defaultValue = "10") int limit) {
        var page = org.springframework.data.domain.PageRequest.of(0, Math.clamp(limit, 1, com.araskos.ecommerce.common.Paging.MAX_SIZE));
        List<OrderRepository.NamedCustomerStats> rows = switch (sortBy) {
            case "orders" -> orderRepository.topCustomersByOrders(OrderStatus.CANCELLED, page);
            case "recent" -> orderRepository.topCustomersByRecent(OrderStatus.CANCELLED, page);
            case "spent" -> orderRepository.topCustomersBySpent(OrderStatus.CANCELLED, page);
            default -> throw new IllegalArgumentException("sortBy must be spent, orders or recent");
        };
        return new TopCustomers(userService.countCustomers(), orderRepository.countCustomersWithOrders(), sortBy,
                rows.stream().map(s -> new TopCustomer(s.getCustomerId(), s.getFirstName() + " " + s.getLastName(),
                        s.getOrders(), s.getSpent() == null ? BigDecimal.ZERO : s.getSpent(), s.getLastOrderAt(),
                        s.getCountedOrders() == null ? 0 : s.getCountedOrders())).toList());
    }

    @io.swagger.v3.oas.annotations.Operation(summary = "Get a customer")
    @GetMapping("/{id}")
    public UserResponse getById(@PathVariable Long id) {
        return UserResponse.from(userService.findCustomer(id));
    }

    @io.swagger.v3.oas.annotations.Operation(summary = "Create a customer")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('CUSTOMERS_MANAGE')")
    public UserResponse create(@Valid @RequestBody CreateUserRequest request) {
        return userService.createCustomer(request);
    }

    @io.swagger.v3.oas.annotations.Operation(summary = "Update a customer")
    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('CUSTOMERS_MANAGE')")
    public UserResponse update(@PathVariable Long id, @Valid @RequestBody UpdateUserRequest request) {
        return userService.updateCustomer(id, request);
    }

    @io.swagger.v3.oas.annotations.Operation(summary = "Delete a customer")
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAuthority('CUSTOMERS_MANAGE')")
    public void delete(@PathVariable Long id) {
        userService.deleteCustomer(id);
    }
}
