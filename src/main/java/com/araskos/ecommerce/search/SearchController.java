package com.araskos.ecommerce.search;

import com.araskos.ecommerce.order.OrderRepository;
import com.araskos.ecommerce.product.ProductRepository;
import com.araskos.ecommerce.security.Actor;
import com.araskos.ecommerce.user.Permission;
import com.araskos.ecommerce.user.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.List;

/**
 * One search box for the whole back office: products, orders and customers in one call.
 * Each group is only searched when the signed-in person may see it.
 */
@io.swagger.v3.oas.annotations.tags.Tag(name = "Search")
@RestController
@RequestMapping("/api/search")
@RequiredArgsConstructor
public class SearchController {

    private static final int PER_GROUP = 5;

    private final ProductRepository productRepository;
    private final OrderRepository orderRepository;
    private final UserRepository userRepository;

    @io.swagger.v3.oas.annotations.Operation(summary = "Search across permitted areas")
    @GetMapping
    @Transactional(readOnly = true)
    public List<Hit> search(@RequestParam String q) {
        String term = com.araskos.ecommerce.common.SearchTerm.of(q);
        List<Hit> hits = new ArrayList<>();
        if (q == null || q.trim().length() < 2) {
            return hits;
        }
        if (Actor.can(Permission.PRODUCTS_VIEW)) {
            productRepository.search(term, null, PageRequest.of(0, PER_GROUP, Sort.by("name"))).forEach(p ->
                    hits.add(new Hit("product", p.getId(), p.getName(), p.getSku() + ", €" + p.getCurrentPrice())));
        }
        if (Actor.can(Permission.ORDERS_VIEW)) {
            orderRepository.search(null, null, term, PageRequest.of(0, PER_GROUP, Sort.by(Sort.Direction.DESC, "createdAt")))
                    .forEach(o -> hits.add(new Hit("order", o.getId(), o.getOrderNumber(),
                            o.getCustomer().getFullName() + ", €" + o.getTotalAmount() + ", " + o.getStatus().name().toLowerCase(java.util.Locale.ROOT))));
        }
        if (Actor.can(Permission.CUSTOMERS_VIEW)) {
            userRepository.searchCustomers(term, PageRequest.of(0, PER_GROUP)).forEach(u ->
                    hits.add(new Hit("customer", u.getId(), u.getFullName(), u.getEmail())));
        }
        return hits;
    }

    public record Hit(String type, Long id, String title, String subtitle) {
    }
}
