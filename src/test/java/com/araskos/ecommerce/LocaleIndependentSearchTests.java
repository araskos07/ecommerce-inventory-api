package com.araskos.ecommerce;

import com.araskos.ecommerce.audit.AuditService;
import com.araskos.ecommerce.order.OrderService;
import com.araskos.ecommerce.order.dto.OrderRequest;
import com.araskos.ecommerce.product.ProductService;
import com.araskos.ecommerce.product.dto.ProductRequest;
import com.araskos.ecommerce.purchase.PurchaseService;
import com.araskos.ecommerce.purchase.dto.PurchaseRequest;
import com.araskos.ecommerce.stock.StockService;
import com.araskos.ecommerce.user.Role;
import com.araskos.ecommerce.user.UserRepository;
import com.araskos.ecommerce.user.UserService;
import com.araskos.ecommerce.user.dto.CreateUserRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;

import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Searching ignores case the same way whatever the server's language is. Under a Turkish default locale,
 * "I".toLowerCase() is a dotless "ı", so comparing a lower-cased column with a lower-cased search word
 * missed every name with a capital I.
 */
@SpringBootTest
class LocaleIndependentSearchTests {

    @Autowired private ProductService products;
    @Autowired private StockService stock;
    @Autowired private OrderService orders;
    @Autowired private UserService users;
    @Autowired private UserRepository userRepository;
    @Autowired private PurchaseService purchases;
    @Autowired private AuditService audit;

    private Locale original;

    @BeforeEach
    void turkishServer() {
        original = Locale.getDefault();
        Locale.setDefault(Locale.forLanguageTag("tr-TR"));
    }

    @AfterEach
    void restoreLocale() {
        Locale.setDefault(original);
    }

    @Test
    void patternCharactersInASearchMatchOnlyThemselves() {
        String tag = "Z" + UUID.randomUUID().toString().substring(0, 6);
        for (String name : List.of("A_B " + tag, "AXB " + tag, "100% " + tag, "1000 " + tag, "C\\D " + tag, "CD " + tag)) {
            String sku = "P-" + UUID.randomUUID().toString().substring(0, 8);
            long id = products.create(new ProductRequest(name, sku, null, null, new BigDecimal("1.00"), 1)).id();
            purchases.create(new PurchaseRequest(name, null, null, null, List.of(new PurchaseRequest.Item(id, 1, new BigDecimal("1.00")))));
        }
        var page = PageRequest.of(0, 20);
        for (String term : List.of("a_b " + tag, "100% " + tag, "c\\d " + tag)) {
            assertThat(products.search(term, null, page).content()).as("products: " + term).hasSize(1);
            assertThat(stock.search(term, false, false, page).content()).as("stock: " + term).hasSize(1);
            assertThat(stock.getMovements(null, term, page).content()).as("movements: " + term).hasSize(1);
            assertThat(purchases.search(null, null, term, page).content()).as("purchases: " + term).hasSize(1);
        }
        assertThat(products.search("%", null, page).content()).extracting(p -> p.name()).allMatch(n -> n.contains("%"));
        assertThat(products.search("_", null, page).content()).extracting(p -> p.name()).allMatch(n -> n.contains("_"));
        assertThat(orders.search(null, null, "%", page).content()).isEmpty();
        assertThat(userRepository.searchCustomers(com.araskos.ecommerce.common.SearchTerm.of("%"), page)).isEmpty();
        assertThat(audit.search("", "100% " + tag, page).content()).isNotEmpty()
                .allSatisfy(e -> assertThat(e.details()).contains("100% " + tag));
    }

    @Test
    void namesWithACapitalIAreFoundWithAnySpelling() {
        String tag = UUID.randomUUID().toString().substring(0, 6).toUpperCase(Locale.ROOT).replaceAll("[^A-Z]", "Q");
        String name = "INDIGO IGLOO " + tag;
        long productId = products.create(new ProductRequest(name, "IGL-" + tag, null, null, new BigDecimal("4.00"), 1)).id();
        stock.applyAdjustment(productId, 5, "Opening stock");
        String email = "ilkim." + tag.toLowerCase(Locale.ROOT) + "@test.local";
        long customer = users.create(new CreateUserRequest("Ilkim", "Idil" + tag, email, null, "Customer123!", Role.CUSTOMER)).id();
        orders.create(new OrderRequest(customer, null, null, List.of(new OrderRequest.Item(productId, 1))));
        purchases.create(new PurchaseRequest("IKI IKLIM " + tag, "INV-I" + tag, null, null,
                List.of(new PurchaseRequest.Item(productId, 1, new BigDecimal("1.00")))));
        var page = PageRequest.of(0, 20);

        for (String term : List.of("indigo igloo " + tag.toLowerCase(Locale.ROOT), "INDIGO IGLOO " + tag, "Indigo Igloo " + tag)) {
            assertThat(products.search(term, null, page).totalElements()).as("products: " + term).isEqualTo(1);
            assertThat(stock.search(term, false, false, page).totalElements()).as("stock: " + term).isEqualTo(1);
            assertThat(stock.getMovements(null, term, page).totalElements()).as("movements: " + term).isEqualTo(3);
            assertThat(audit.search("", term, page).totalElements()).as("audit: " + term).isPositive();
        }
        for (String term : List.of("ilkim idil" + tag.toLowerCase(Locale.ROOT), "ILKIM IDIL" + tag)) {
            assertThat(orders.search(null, null, term, page).totalElements()).as("orders: " + term).isEqualTo(1);
            assertThat(userRepository.searchCustomers(term, page)).as("customers: " + term).hasSize(1);
        }
        for (String term : List.of("iki iklim " + tag.toLowerCase(Locale.ROOT), "IKI IKLIM " + tag)) {
            assertThat(purchases.search(null, null, term, page).totalElements()).as("purchases: " + term).isEqualTo(1);
        }
    }
}
