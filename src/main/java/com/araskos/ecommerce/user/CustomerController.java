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

    @GetMapping
    public List<UserResponse> getAll() {
        return userService.getAll(Role.CUSTOMER);
    }

    /** Order count, lifetime value and last order per customer, for the customer list. One grouped query. */
    @GetMapping("/stats")
    public List<CustomerStats> stats() {
        return orderRepository.customerStats(OrderStatus.CANCELLED).stream()
                .map(s -> new CustomerStats(s.getCustomerId(), s.getOrders(),
                        s.getSpent() == null ? BigDecimal.ZERO : s.getSpent(), s.getLastOrderAt(),
                        s.getCountedOrders() == null ? 0 : s.getCountedOrders()))
                .toList();
    }

    @GetMapping("/{id}")
    public UserResponse getById(@PathVariable Long id) {
        return UserResponse.from(userService.findCustomer(id));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('CUSTOMERS_MANAGE')")
    public UserResponse create(@Valid @RequestBody CreateUserRequest request) {
        return userService.createCustomer(request);
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('CUSTOMERS_MANAGE')")
    public UserResponse update(@PathVariable Long id, @Valid @RequestBody UpdateUserRequest request) {
        return userService.updateCustomer(id, request);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAuthority('CUSTOMERS_MANAGE')")
    public void delete(@PathVariable Long id) {
        userService.deleteCustomer(id);
    }
}
