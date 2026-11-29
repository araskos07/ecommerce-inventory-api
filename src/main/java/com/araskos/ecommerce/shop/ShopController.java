package com.araskos.ecommerce.shop;

import com.araskos.ecommerce.address.AddressService;
import com.araskos.ecommerce.address.dto.AddressRequest;
import com.araskos.ecommerce.address.dto.AddressResponse;
import com.araskos.ecommerce.category.CategoryService;
import com.araskos.ecommerce.category.dto.CategoryResponse;
import com.araskos.ecommerce.common.PageResponse;
import com.araskos.ecommerce.common.Paging;
import com.araskos.ecommerce.order.OrderService;
import com.araskos.ecommerce.order.dto.OrderRequest;
import com.araskos.ecommerce.order.dto.OrderResponse;
import com.araskos.ecommerce.product.ProductService;
import com.araskos.ecommerce.security.CurrentUser;
import com.araskos.ecommerce.shop.dto.CheckoutRequest;
import com.araskos.ecommerce.shop.dto.ShopProduct;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * The customer-facing API used by the storefront.
 * Catalogue endpoints are public; everything under /me works only on the signed-in customer's own data.
 */
@RestController
@RequestMapping("/api/shop")
@RequiredArgsConstructor
public class ShopController {

    private final ShopService shopService;
    private final CategoryService categoryService;
    private final AddressService addressService;
    private final OrderService orderService;

    @GetMapping("/categories")
    public List<CategoryResponse> categories() {
        return categoryService.getAll();
    }

    @GetMapping("/products")
    public PageResponse<ShopProduct> products(@RequestParam(required = false) String search,
                                              @RequestParam(required = false) Long categoryId,
                                              @RequestParam(required = false) String sort,
                                              @RequestParam(required = false) Integer page,
                                              @RequestParam(required = false) Integer size) {
        return shopService.search(search, categoryId,
                Paging.of(page, size == null ? 12 : Math.min(size, 48), sort, ProductService.SORTABLE,
                        Sort.by(Sort.Direction.DESC, "id")));
    }

    @GetMapping("/products/{id}")
    public ShopProduct product(@PathVariable Long id) {
        return shopService.getProduct(id);
    }

    @GetMapping("/me/addresses")
    public List<AddressResponse> myAddresses(@AuthenticationPrincipal Jwt jwt) {
        return addressService.getAll(CurrentUser.id(jwt));
    }

    @PostMapping("/me/addresses")
    @ResponseStatus(HttpStatus.CREATED)
    public AddressResponse addAddress(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody AddressRequest request) {
        return addressService.create(CurrentUser.id(jwt), request);
    }

    @GetMapping("/me/orders")
    public List<OrderResponse> myOrders(@AuthenticationPrincipal Jwt jwt) {
        return orderService.getForCustomer(CurrentUser.id(jwt));
    }

    @GetMapping("/me/orders/{id}")
    public OrderResponse myOrder(@AuthenticationPrincipal Jwt jwt, @PathVariable Long id) {
        return orderService.getForCustomer(CurrentUser.id(jwt), id);
    }

    @PostMapping("/me/orders")
    @ResponseStatus(HttpStatus.CREATED)
    public OrderResponse checkout(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody CheckoutRequest request) {
        List<OrderRequest.Item> items = request.items().stream()
                .map(i -> new OrderRequest.Item(i.productId(), i.quantity()))
                .toList();
        return orderService.create(new OrderRequest(CurrentUser.id(jwt), request.addressId(), request.note(), items));
    }

    @PostMapping("/me/orders/{id}/cancel")
    public OrderResponse cancel(@AuthenticationPrincipal Jwt jwt, @PathVariable Long id) {
        return orderService.cancelForCustomer(CurrentUser.id(jwt), id);
    }
}
