package com.araskos.ecommerce.config;

import com.araskos.ecommerce.address.AddressService;
import com.araskos.ecommerce.address.dto.AddressRequest;
import com.araskos.ecommerce.category.CategoryRepository;
import com.araskos.ecommerce.category.CategoryService;
import com.araskos.ecommerce.category.dto.CategoryRequest;
import com.araskos.ecommerce.order.OrderService;
import com.araskos.ecommerce.order.dto.OrderRequest;
import com.araskos.ecommerce.order.dto.OrderResponse;
import com.araskos.ecommerce.product.ProductRepository;
import com.araskos.ecommerce.product.ProductService;
import com.araskos.ecommerce.product.dto.ProductRequest;
import com.araskos.ecommerce.purchase.PurchaseService;
import com.araskos.ecommerce.purchase.dto.PurchaseRequest;
import com.araskos.ecommerce.user.Role;
import com.araskos.ecommerce.user.UserService;
import com.araskos.ecommerce.user.dto.CreateUserRequest;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Fills an empty database with realistic demo data so the dashboard has something to show.
 * Runs only once (when there are no products) and can be turned off with app.demo-data.enabled=false.
 * All data goes through the normal services, so stock movements and price history are created too.
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.demo-data.enabled", havingValue = "true", matchIfMissing = true)
public class DemoDataSeeder implements ApplicationRunner {

    private final ProductRepository productRepository;
    private final CategoryRepository categoryRepository;
    private final CategoryService categoryService;
    private final ProductService productService;
    private final UserService userService;
    private final AddressService addressService;
    private final PurchaseService purchaseService;
    private final OrderService orderService;
    private final EntityManager entityManager;
    private final TransactionTemplate transactionTemplate;

    // Not @Transactional on purpose: every service call commits on its own,
    // so one rejected demo order does not roll back everything else.
    @Override
    public void run(ApplicationArguments args) {
        if (productRepository.countByDeletedAtIsNull() > 0) {
            return;
        }
        log.info("Empty database detected - loading demo data");

        Long electronics = category("Electronics", "Phones, computers and accessories", null);
        Long phones = category("Smartphones", "Mobile phones", electronics);
        Long laptops = category("Laptops", "Notebooks and ultrabooks", electronics);
        Long audio = category("Audio", "Headphones and speakers", electronics);
        Long home = category("Home & Kitchen", "Everything for the home", null);
        Long coffee = category("Coffee", "Coffee machines and accessories", home);
        Long sports = category("Sports & Outdoors", "Gear for an active life", null);

        List<Long> products = new ArrayList<>();
        products.add(product("Nova X1 Smartphone 128 GB", "PHN-NX1-128", phones, "649.00", 8, "6.5\" OLED display, dual camera, 5G"));
        products.add(product("Nova X1 Pro Smartphone 256 GB", "PHN-NX1P-256", phones, "899.00", 5, "Pro camera system and 120 Hz display"));
        products.add(product("Orbit Lite Smartphone 64 GB", "PHN-ORB-064", phones, "299.00", 10, "Affordable everyday phone with long battery life"));
        products.add(product("AeroBook 14 Laptop", "LPT-AER-14", laptops, "1099.00", 4, "14\" ultrabook, 16 GB RAM, 512 GB SSD"));
        products.add(product("AeroBook 16 Pro Laptop", "LPT-AER-16P", laptops, "1749.00", 3, "16\" performance laptop for creators"));
        products.add(product("Pulse ANC Headphones", "AUD-PLS-ANC", audio, "199.00", 8, "Wireless over-ear headphones with noise cancelling"));
        products.add(product("Pulse Buds True Wireless", "AUD-PLS-BDS", audio, "89.00", 15, "Compact earbuds with charging case"));
        products.add(product("Boom Mini Bluetooth Speaker", "AUD-BOM-MIN", audio, "59.00", 10, "Waterproof portable speaker"));
        products.add(product("Barista One Espresso Machine", "COF-BAR-ONE", coffee, "429.00", 3, "15-bar pump espresso machine with steam wand"));
        products.add(product("Burr Grinder Classic", "COF-GRD-CLS", coffee, "119.00", 5, "40 settings conical burr grinder"));
        products.add(product("Trail Runner Backpack 30 L", "SPT-TRL-30L", sports, "79.00", 6, "Lightweight hiking backpack"));
        products.add(product("Flex Yoga Mat", "SPT-YOG-MAT", sports, "35.00", 12, "Non-slip 6 mm training mat"));

        // Stock comes in through purchases, exactly like in real life
        purchase("TechSource Distribution", "INV-2026-1101", 13, products.subList(0, 8), new int[]{40, 20, 50, 15, 9, 35, 80, 45});
        purchase("HomeGoods Wholesale", "INV-2026-1107", 9, products.subList(8, 10), new int[]{12, 25});
        purchase("ActiveLife Supplies", "INV-2026-1112", 6, products.subList(10, 12), new int[]{30, 60});

        // A price change, so the price history is not empty
        changePrice(products.get(0), "599.00");

        List<long[]> customers = new ArrayList<>();
        userService.create(new CreateUserRequest("Admin", "User", "admin@ecommerce.local", null, "Admin123!", Role.ADMIN));
        customers.add(customer("Anna", "Nowak", "anna.nowak@example.com", "+48501234567", "Ul. Półwiejska 12", "Poznań", "61-888", "Poland"));
        customers.add(customer("Jakub", "Kowalski", "jakub.kowalski@example.com", "+48502345678", "Ul. Marszałkowska 84", "Warsaw", "00-514", "Poland"));
        customers.add(customer("Elif", "Yılmaz", "elif.yilmaz@example.com", "+905321234567", "Bağdat Cd. 210", "Istanbul", "34728", "Turkey"));
        customers.add(customer("Lukas", "Schmidt", "lukas.schmidt@example.com", "+4915112345678", "Torstraße 45", "Berlin", "10119", "Germany"));
        customers.add(customer("Zofia", "Wiśniewska", "zofia.wisniewska@example.com", "+48503456789", "Ul. Floriańska 7", "Kraków", "31-019", "Poland"));
        customers.add(customer("Mehmet", "Demir", "mehmet.demir@example.com", "+905339876543", "Kızılay Mh. 18", "Ankara", "06420", "Turkey"));

        Random random = new Random(42);
        for (int i = 0; i < 26; i++) {
            long[] customer = customers.get(random.nextInt(customers.size()));
            List<OrderRequest.Item> items = new ArrayList<>();
            int lines = 1 + random.nextInt(3);
            for (int l = 0; l < lines; l++) {
                items.add(new OrderRequest.Item(products.get(random.nextInt(products.size())), 1 + random.nextInt(2)));
            }
            try {
                OrderResponse order = orderService.create(new OrderRequest(customer[0], customer[1], null, items));
                int daysAgo = random.nextInt(14);
                backdate(order.id(), LocalDateTime.now().minusDays(daysAgo).minusMinutes(random.nextInt(600)));
                if (daysAgo > 2) {
                    orderService.complete(order.id());
                } else if (i % 9 == 0) {
                    orderService.cancel(order.id());
                }
            } catch (RuntimeException ex) {
                // Not enough stock for a random order: just skip it, like a rejected checkout
                log.debug("Skipped demo order: {}", ex.getMessage());
            }
        }
        log.info("Demo data loaded");
    }

    private Long category(String name, String description, Long parentId) {
        return categoryRepository.findByNameIgnoreCaseAndDeletedAtIsNull(name)
                .map(c -> c.getId())
                .orElseGet(() -> categoryService.create(new CategoryRequest(name, description, parentId)).id());
    }

    private Long product(String name, String sku, Long categoryId, String price, int lowStock, String description) {
        return productService.create(new ProductRequest(name, sku, description, categoryId, new BigDecimal(price), lowStock)).id();
    }

    private void changePrice(Long productId, String newPrice) {
        var p = productService.getById(productId);
        productService.update(productId, new ProductRequest(p.name(), p.sku(), p.description(), p.categoryId(),
                new BigDecimal(newPrice), p.lowStockThreshold()));
    }

    private void purchase(String supplier, String invoice, int daysAgo, List<Long> productIds, int[] quantities) {
        List<PurchaseRequest.Item> items = new ArrayList<>();
        for (int i = 0; i < productIds.size(); i++) {
            var product = productService.getById(productIds.get(i));
            BigDecimal cost = product.price().multiply(new BigDecimal("0.62")).setScale(2, java.math.RoundingMode.HALF_UP);
            items.add(new PurchaseRequest.Item(productIds.get(i), quantities[i], cost));
        }
        purchaseService.create(new PurchaseRequest(supplier, invoice, LocalDate.now().minusDays(daysAgo), null, items));
    }

    private long[] customer(String first, String last, String email, String phone,
                            String street, String city, String postal, String country) {
        Long userId = userService.create(new CreateUserRequest(first, last, email, phone, "Customer123!", Role.CUSTOMER)).id();
        Long addressId = addressService.create(userId, new AddressRequest("Home", street, null, city, postal, country)).id();
        return new long[]{userId, addressId};
    }

    private void backdate(Long orderId, LocalDateTime createdAt) {
        transactionTemplate.executeWithoutResult(status -> entityManager
                .createQuery("update Order o set o.createdAt = :createdAt where o.id = :id")
                .setParameter("createdAt", createdAt)
                .setParameter("id", orderId)
                .executeUpdate());
    }
}
