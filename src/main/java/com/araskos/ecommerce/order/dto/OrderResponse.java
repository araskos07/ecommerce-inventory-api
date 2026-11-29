package com.araskos.ecommerce.order.dto;

import com.araskos.ecommerce.address.Address;
import com.araskos.ecommerce.order.Order;
import com.araskos.ecommerce.order.OrderItem;
import com.araskos.ecommerce.order.OrderStatus;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

public record OrderResponse(
        Long id,
        String orderNumber,
        Long customerId,
        String customerName,
        String customerEmail,
        String shippingAddress,
        OrderStatus status,
        BigDecimal totalAmount,
        String note,
        int itemCount,
        List<Item> items,
        LocalDateTime createdAt,
        LocalDateTime updatedAt
) {
    public record Item(Long productId, String productName, String sku, int quantity,
                       BigDecimal unitPrice, BigDecimal lineTotal) {
        static Item from(OrderItem i) {
            return new Item(i.getProduct().getId(), i.getProduct().getName(), i.getProduct().getSku(),
                    i.getQuantity(), i.getUnitPrice(), i.getLineTotal());
        }
    }

    public static OrderResponse from(Order o) {
        List<Item> items = o.getItems().stream().map(Item::from).toList();
        return new OrderResponse(o.getId(), o.getOrderNumber(), o.getCustomer().getId(),
                o.getCustomer().getFullName(), o.getCustomer().getEmail(), format(o.getShippingAddress()),
                o.getStatus(), o.getTotalAmount(), o.getNote(), items.stream().mapToInt(Item::quantity).sum(),
                items, o.getCreatedAt(), o.getUpdatedAt());
    }

    private static String format(Address a) {
        if (a == null) {
            return null;
        }
        String district = a.getDistrict() != null ? a.getDistrict() + ", " : "";
        return "%s: %s, %s%s, %s".formatted(a.getTitle(), a.getAddressLine(), district, a.getCity(), a.getCountry());
    }
}
