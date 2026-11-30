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
import com.araskos.ecommerce.product.dto.ProductResponse;
import com.araskos.ecommerce.purchase.PurchaseService;
import com.araskos.ecommerce.purchase.dto.PurchaseRequest;
import com.araskos.ecommerce.purchase.dto.PurchaseResponse;
import com.araskos.ecommerce.stock.StockRepository;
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
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

/**
 * Fills an empty database with five months of realistic shop history, so the dashboard and reports
 * have something meaningful to show.
 *
 * It simulates the shop day by day through the normal services: deliveries from suppliers restock
 * products that run out, customers place orders, older orders are completed and a few are cancelled.
 * Afterwards the timestamps are moved back to the simulated day. Runs only when there are no products
 * and can be turned off with app.demo-data.enabled=false.
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.demo-data.enabled", havingValue = "true", matchIfMissing = true)
public class DemoDataSeeder implements ApplicationRunner {

    private static final int DAYS = 150;

    private final ProductRepository productRepository;
    private final CategoryRepository categoryRepository;
    private final StockRepository stockRepository;
    private final CategoryService categoryService;
    private final ProductService productService;
    private final UserService userService;
    private final AddressService addressService;
    private final PurchaseService purchaseService;
    private final OrderService orderService;
    private final EntityManager entityManager;
    private final TransactionTemplate transactionTemplate;
    private final DemoTeamSeeder teamSeeder;

    private final Random random = new Random(7);

    private record Item(Long id, String supplier, int popularity) {
    }

    // Not @Transactional on purpose: every service call commits on its own,
    // so one rejected demo order does not roll back everything else.
    @Override
    public void run(ApplicationArguments args) {
        com.araskos.ecommerce.security.Actor.runAsSystem(this::seed);
    }

    private void seed() {
        if (productRepository.countByDeletedAtIsNull() == 0) {
            simulateShop();
        }
        teamSeeder.ensureTeam();
    }

    private void simulateShop() {
        long started = System.currentTimeMillis();
        log.info("Empty database detected - simulating {} days of demo shop history", DAYS);

        Long electronics = category("Electronics", "Phones, computers and accessories", null);
        Long phones = category("Smartphones", "Mobile phones", electronics);
        Long laptops = category("Laptops", "Notebooks and ultrabooks", electronics);
        Long audio = category("Audio", "Headphones and speakers", electronics);
        Long home = category("Home & Kitchen", "Everything for the home", null);
        Long coffee = category("Coffee", "Coffee machines and brewing gear", home);
        Long sports = category("Sports & Outdoors", "Gear for an active life", null);

        String tech = "TechSource Distribution";
        String homeGoods = "HomeGoods Wholesale";
        String active = "ActiveLife Supplies";
        List<Item> items = new ArrayList<>(List.of(
                item("Nova X1 Smartphone 128 GB", "PHN-NX1-128", phones, "649.00", 8, "6.5\" OLED display, dual camera and 5G.", tech, 6),
                item("Nova X1 Pro Smartphone 256 GB", "PHN-NX1P-256", phones, "899.00", 5, "Pro camera system, 120 Hz display and 256 GB storage.", tech, 4),
                item("Orbit Lite Smartphone 64 GB", "PHN-ORB-064", phones, "299.00", 8, "Affordable everyday phone with two-day battery life.", tech, 7),
                item("AeroBook 14 Laptop", "LPT-AER-14", laptops, "1099.00", 4, "14\" ultrabook with 16 GB RAM and a 512 GB SSD.", tech, 3),
                item("AeroBook 16 Pro Laptop", "LPT-AER-16P", laptops, "1749.00", 3, "16\" performance laptop for creators and developers.", tech, 2),
                item("AeroBook Sleeve 14\"", "LPT-SLV-14", laptops, "39.00", 10, "Padded water-resistant sleeve for 13-14\" laptops.", tech, 6),
                item("Pulse ANC Headphones", "AUD-PLS-ANC", audio, "199.00", 6, "Wireless over-ear headphones with active noise cancelling.", tech, 7),
                item("Pulse Buds True Wireless", "AUD-PLS-BDS", audio, "89.00", 12, "Compact earbuds with a pocket-size charging case.", tech, 10),
                item("Boom Mini Bluetooth Speaker", "AUD-BOM-MIN", audio, "59.00", 10, "Waterproof portable speaker with 12-hour battery.", tech, 8),
                item("Studio Monitor Speakers (pair)", "AUD-STU-MON", audio, "249.00", 3, "Active bookshelf speakers for desk and studio.", tech, 2),
                item("Barista One Espresso Machine", "COF-BAR-ONE", coffee, "429.00", 3, "15-bar espresso machine with a steam wand.", homeGoods, 3),
                item("Burr Grinder Classic", "COF-GRD-CLS", coffee, "119.00", 5, "Conical burr grinder with 40 grind settings.", homeGoods, 4),
                item("Pour-Over Kettle 1 L", "COF-KTL-POR", coffee, "45.00", 8, "Gooseneck kettle for precise pour-over brewing.", homeGoods, 6),
                item("Trail Runner Backpack 30 L", "SPT-TRL-30L", sports, "79.00", 6, "Lightweight hiking backpack with rain cover.", active, 5),
                item("Flex Yoga Mat", "SPT-YOG-MAT", sports, "35.00", 10, "Non-slip 6 mm training mat.", active, 8),
                item("Summit Trekking Poles", "SPT-SUM-PLS", sports, "69.00", 6, "Foldable carbon trekking poles, pair.", active, 3)));

        userService.create(new CreateUserRequest("Aras", "Kos", "admin@ecommerce.local", null, "Admin123!", Role.OWNER));
        List<long[]> customers = createCustomers();

        LocalDate start = LocalDate.now().minusDays(DAYS);
        // Opening stock, delivered on day one
        restock(start, items, items.stream().map(Item::id).toList(), 25, 45);

        // Two price changes during the period, so the price history tells a story
        int priceDropDay = DAYS - 60;
        int priceRiseDay = DAYS - 25;
        // These two are left to run low near the end, so the dashboard has something to warn about
        Set<Long> runDown = Set.of(items.get(10).id(), items.get(4).id());

        List<Item> weighted = new ArrayList<>();
        items.forEach(i -> {
            for (int w = 0; w < i.popularity(); w++) {
                weighted.add(i);
            }
        });

        int created = 0;
        for (int day = 1; day <= DAYS; day++) {
            LocalDate date = start.plusDays(day);
            boolean lateInPeriod = day > DAYS - 30;
            if (day == priceDropDay) {
                changePrice(items.get(0).id(), "599.00", date);
            }
            if (day == priceRiseDay) {
                changePrice(items.get(11).id(), "129.00", date);
            }
            for (int n = ordersOn(date, day); n > 0; n--) {
                Map<Long, Integer> wanted = new LinkedHashMap<>();
                int lines = 1 + (random.nextInt(10) < 7 ? 0 : 1 + random.nextInt(2));
                for (int l = 0; l < lines; l++) {
                    Item pick = weighted.get(random.nextInt(weighted.size()));
                    wanted.merge(pick.id(), 1 + (random.nextInt(5) == 0 ? 1 : 0), Integer::sum);
                }
                // Restock anything that would not cover this order (except the products left to run low)
                List<Long> empty = wanted.entrySet().stream()
                        .filter(e -> stockOf(e.getKey()) < e.getValue())
                        .filter(e -> !(runDown.contains(e.getKey()) && lateInPeriod))
                        .map(Map.Entry::getKey)
                        .toList();
                if (!empty.isEmpty()) {
                    restock(date, items, empty, 20, 40);
                }
                long[] customer = customers.get(random.nextInt(customers.size()));
                List<OrderRequest.Item> request = wanted.entrySet().stream()
                        .map(e -> new OrderRequest.Item(e.getKey(), e.getValue()))
                        .toList();
                try {
                    OrderResponse order = orderService.create(new OrderRequest(customer[0], customer[1], null, request));
                    finish(order, date, DAYS - day);
                    created++;
                } catch (RuntimeException ex) {
                    log.debug("Skipped demo order: {}", ex.getMessage());
                }
            }
        }
        // The simulation ran as "System"; its audit entries would all carry today's date, so drop them.
        // The team seeder writes a small, realistic history instead.
        transactionTemplate.executeWithoutResult(status ->
                entityManager.createQuery("delete from AuditLog").executeUpdate());
        log.info("Demo data loaded: {} orders in {} ms", created, System.currentTimeMillis() - started);
    }

    /** More orders at weekends and a slow upward trend over the period. */
    private int ordersOn(LocalDate date, int day) {
        double base = 1.2 + day / (double) DAYS * 1.6;
        if (date.getDayOfWeek() == DayOfWeek.SATURDAY || date.getDayOfWeek() == DayOfWeek.SUNDAY) {
            base += 1.0;
        }
        return Math.max(0, (int) Math.round(base + random.nextGaussian() * 1.1));
    }

    private void finish(OrderResponse order, LocalDate date, int daysAgo) {
        LocalDateTime placed = date.atTime(8 + random.nextInt(14), random.nextInt(60));
        LocalDateTime updated = placed;
        if (daysAgo > 3) {
            if (random.nextInt(100) < 6) {
                orderService.cancel(order.id());
                updated = placed.plusHours(2 + random.nextInt(20));
            } else {
                orderService.complete(order.id());
                updated = placed.plusDays(1 + random.nextInt(3));
            }
        } else if (daysAgo == 0 && placed.isAfter(LocalDateTime.now())) {
            placed = LocalDateTime.now().minusMinutes(5 + random.nextInt(120));
            updated = placed;
        }
        LocalDateTime createdAt = placed;
        LocalDateTime updatedAt = updated;
        transactionTemplate.executeWithoutResult(status -> {
            entityManager.createQuery("update Order o set o.createdAt = :c, o.updatedAt = :u where o.id = :id")
                    .setParameter("c", createdAt).setParameter("u", updatedAt).setParameter("id", order.id())
                    .executeUpdate();
            entityManager.createQuery("update StockMovement m set m.createdAt = :c where m.reference = :ref and m.type = com.araskos.ecommerce.stock.MovementType.SALE")
                    .setParameter("c", createdAt).setParameter("ref", order.orderNumber()).executeUpdate();
            entityManager.createQuery("update StockMovement m set m.createdAt = :c where m.reference = :ref and m.type = com.araskos.ecommerce.stock.MovementType.SALE_CANCEL")
                    .setParameter("c", updatedAt).setParameter("ref", order.orderNumber()).executeUpdate();
        });
    }

    private void restock(LocalDate date, List<Item> all, List<Long> productIds, int min, int max) {
        Map<String, List<PurchaseRequest.Item>> bySupplier = new LinkedHashMap<>();
        for (Long id : productIds) {
            Item item = all.stream().filter(i -> i.id().equals(id)).findFirst().orElseThrow();
            ProductResponse product = productService.getById(id);
            BigDecimal cost = product.price().multiply(new BigDecimal("0.62")).setScale(2, RoundingMode.HALF_UP);
            bySupplier.computeIfAbsent(item.supplier(), s -> new ArrayList<>())
                    .add(new PurchaseRequest.Item(id, min + random.nextInt(max - min + 1), cost));
        }
        bySupplier.forEach((supplier, lines) -> {
            String invoice = "INV-%s-%03d".formatted(date.toString().replace("-", ""), random.nextInt(1000));
            PurchaseResponse purchase = purchaseService.create(new PurchaseRequest(supplier, invoice, date, null, lines));
            LocalDateTime at = date.atTime(7, 30);
            transactionTemplate.executeWithoutResult(status -> {
                entityManager.createQuery("update Purchase p set p.createdAt = :c, p.updatedAt = :c where p.id = :id")
                        .setParameter("c", at).setParameter("id", purchase.id()).executeUpdate();
                entityManager.createQuery("update StockMovement m set m.createdAt = :c where m.reference like :ref")
                        .setParameter("c", at).setParameter("ref", "Purchase #" + purchase.id() + " -%").executeUpdate();
            });
        });
    }

    private void changePrice(Long productId, String newPrice, LocalDate date) {
        ProductResponse p = productService.getById(productId);
        productService.update(productId, new ProductRequest(p.name(), p.sku(), p.description(), p.categoryId(),
                new BigDecimal(newPrice), p.lowStockThreshold()));
        transactionTemplate.executeWithoutResult(status -> entityManager.createQuery("""
                        update ProductPrice pp set pp.validFrom = :at
                        where pp.id = (select max(x.id) from ProductPrice x where x.product.id = :pid)
                        """)
                .setParameter("at", date.atTime(9, 0)).setParameter("pid", productId).executeUpdate());
    }

    private int stockOf(Long productId) {
        return stockRepository.findByProductId(productId).map(s -> s.getQuantity()).orElse(0);
    }

    private Long category(String name, String description, Long parentId) {
        return categoryRepository.findByNameIgnoreCaseAndDeletedAtIsNull(name)
                .map(c -> c.getId())
                .orElseGet(() -> categoryService.create(new CategoryRequest(name, description, parentId)).id());
    }

    private Item item(String name, String sku, Long categoryId, String price, int lowStock, String description,
                      String supplier, int popularity) {
        Long id = productService.create(new ProductRequest(name, sku, description, categoryId, new BigDecimal(price), lowStock)).id();
        // Products were "created" when the shop opened
        LocalDateTime opened = LocalDate.now().minusDays(DAYS).atTime(9, 0);
        transactionTemplate.executeWithoutResult(status -> {
            entityManager.createQuery("update Product p set p.createdAt = :c, p.updatedAt = :c where p.id = :id")
                    .setParameter("c", opened).setParameter("id", id).executeUpdate();
            entityManager.createQuery("update ProductPrice pp set pp.validFrom = :c where pp.product.id = :id")
                    .setParameter("c", opened).setParameter("id", id).executeUpdate();
        });
        return new Item(id, supplier, popularity);
    }

    private List<long[]> createCustomers() {
        String[][] people = {
                {"Anna", "Nowak", "+48501234567", "Ul. Półwiejska 12", "Poznań", "61-888", "Poland"},
                {"Jakub", "Kowalski", "+48502345678", "Ul. Marszałkowska 84", "Warsaw", "00-514", "Poland"},
                {"Elif", "Yılmaz", "+905321234567", "Bağdat Cd. 210", "Istanbul", "34728", "Turkey"},
                {"Lukas", "Schmidt", "+4915112345678", "Torstraße 45", "Berlin", "10119", "Germany"},
                {"Zofia", "Wiśniewska", "+48503456789", "Ul. Floriańska 7", "Kraków", "31-019", "Poland"},
                {"Mehmet", "Demir", "+905339876543", "Kızılay Mh. 18", "Ankara", "06420", "Turkey"},
                {"Lena", "Müller", "+4917623456789", "Sendlinger Str. 30", "Munich", "80331", "Germany"},
                {"Piotr", "Zieliński", "+48504567890", "Ul. Piotrkowska 101", "Łódź", "90-425", "Poland"},
                {"Sofia", "Rossi", "+393471234567", "Via Torino 52", "Milan", "20123", "Italy"},
                {"Emre", "Kaya", "+905301112233", "Alsancak Kordon 9", "Izmir", "35220", "Turkey"},
                {"Marta", "Lewandowska", "+48505678901", "Ul. Długa 23", "Gdańsk", "80-827", "Poland"},
                {"Jonas", "Weber", "+4915223456780", "Schanzenstraße 12", "Hamburg", "20357", "Germany"},
                {"Chloé", "Martin", "+33612345678", "Rue Oberkampf 41", "Paris", "75011", "France"},
                {"Tomasz", "Wójcik", "+48506789012", "Ul. Świdnicka 18", "Wrocław", "50-068", "Poland"},
                {"Ayşe", "Çelik", "+905352223344", "Nilüfer Cd. 4", "Bursa", "16110", "Turkey"},
                {"Daniel", "Novák", "+420601234567", "Vinohradská 60", "Prague", "12000", "Czechia"},
                {"Julia", "Kamińska", "+48507890123", "Ul. Grunwaldzka 55", "Poznań", "60-352", "Poland"},
                {"Felix", "Bauer", "+4916098765432", "Königstraße 22", "Stuttgart", "70173", "Germany"},
        };
        List<long[]> result = new ArrayList<>();
        for (String[] p : people) {
            String email = (ascii(p[0]) + "." + ascii(p[1]) + "@example.com").toLowerCase(java.util.Locale.ROOT);
            Long userId = userService.create(new CreateUserRequest(p[0], p[1], email, p[2], "Customer123!", Role.CUSTOMER)).id();
            Long addressId = addressService.create(userId, new AddressRequest("Home", p[3], null, p[4], p[5], p[6])).id();
            LocalDateTime joined = LocalDate.now().minusDays(DAYS + 1 + random.nextInt(90)).atTime(10 + random.nextInt(10), random.nextInt(60));
            transactionTemplate.executeWithoutResult(status -> entityManager
                    .createQuery("update User u set u.createdAt = :c, u.updatedAt = :c where u.id = :id")
                    .setParameter("c", joined).setParameter("id", userId).executeUpdate());
            result.add(new long[]{userId, addressId});
        }
        return result;
    }

    private static String ascii(String text) {
        return java.text.Normalizer.normalize(text.replace("ı", "i").replace("ł", "l").replace("Ł", "L"),
                java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "");
    }
}
