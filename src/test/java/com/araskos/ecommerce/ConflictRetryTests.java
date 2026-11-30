package com.araskos.ecommerce;

import com.araskos.ecommerce.order.OrderController;
import com.araskos.ecommerce.order.dto.OrderRequest;
import com.araskos.ecommerce.product.ProductService;
import com.araskos.ecommerce.product.dto.ProductRequest;
import com.araskos.ecommerce.purchase.PurchaseController;
import com.araskos.ecommerce.purchase.dto.PurchaseRequest;
import com.araskos.ecommerce.stock.StockController;
import com.araskos.ecommerce.stock.StockService;
import com.araskos.ecommerce.stock.dto.StockAdjustmentRequest;
import com.araskos.ecommerce.user.Role;
import com.araskos.ecommerce.user.UserService;
import com.araskos.ecommerce.user.dto.CreateUserRequest;
import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Creating an order or a purchase and adjusting stock are repeated (twice at most) when another request
 * changed the same stock row in between, so a short collision no longer reaches the user. Each test makes
 * another connection bump the stock row right after the command has read it, a given number of times.
 */
@SpringBootTest(properties = "spring.jpa.properties.hibernate.session_factory.interceptor=com.araskos.ecommerce.StockReadInterference")
class ConflictRetryTests {

    @Autowired private OrderController orders;
    @Autowired private PurchaseController purchases;
    @Autowired private StockController stockController;
    @Autowired private ProductService products;
    @Autowired private StockService stock;
    @Autowired private UserService users;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private WebApplicationContext context;

    @BeforeEach
    void setUp() {
        StockReadInterference.reset(jdbc);
        signInAs(Role.OWNER);
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
        StockReadInterference.reset(jdbc);
    }

    @Test
    void anOrderThatMeetsOneConcurrentStockChangeIsCreatedOnTheSecondAttempt() {
        long product = productWithStock(10);
        long customer = customer();
        StockReadInterference.interferences.set(1);
        StockReadInterference.reads.set(0);

        var order = orders.create(new OrderRequest(customer, null, null, List.of(new OrderRequest.Item(product, 3))));

        assertThat(order.status().name()).isEqualTo("PENDING");
        assertThat(StockReadInterference.reads.get()).isEqualTo(2);
        // 10 - 1 taken by the other request - 3 sold
        assertThat(quantity(product)).isEqualTo(6);
        assertThat(ordersOf(customer)).isEqualTo(1);
        assertThat(movements(product, "SALE")).isEqualTo(1);
    }

    @Test
    void anOrderThatKeepsConflictingFailsAfterTwoRetriesAndLeavesNothingBehind() {
        long product = productWithStock(10);
        long customer = customer();
        StockReadInterference.interferences.set(5);
        StockReadInterference.reads.set(0);

        assertThatThrownBy(() -> orders.create(new OrderRequest(customer, null, null, List.of(new OrderRequest.Item(product, 3)))))
                .isInstanceOf(ObjectOptimisticLockingFailureException.class);

        assertThat(StockReadInterference.reads.get()).isEqualTo(3);
        assertThat(quantity(product)).isEqualTo(7);
        assertThat(ordersOf(customer)).isZero();
        assertThat(movements(product, "SALE")).isZero();
    }

    @Test
    void aPurchaseThatMeetsOneConcurrentStockChangeIsReceivedOnTheSecondAttempt() {
        long product = productWithStock(10);
        String supplier = "Retry " + UUID.randomUUID();
        StockReadInterference.interferences.set(1);
        StockReadInterference.reads.set(0);

        var purchase = purchases.create(new PurchaseRequest(supplier, null, null, null,
                List.of(new PurchaseRequest.Item(product, 4, new BigDecimal("1.00")))));

        assertThat(purchase.status().name()).isEqualTo("RECEIVED");
        assertThat(StockReadInterference.reads.get()).isEqualTo(2);
        assertThat(quantity(product)).isEqualTo(13);
        assertThat(jdbc.queryForObject("select count(*) from buying where supplier_name = ?", Long.class, supplier)).isEqualTo(1);
    }

    @Test
    void anAdjustmentThatMeetsOneConcurrentStockChangeIsAppliedOnTheSecondAttempt() {
        long product = productWithStock(10);
        StockReadInterference.interferences.set(1);
        StockReadInterference.reads.set(0);

        var result = stockController.adjust(new StockAdjustmentRequest(product, -2, "Counted"));

        assertThat(result.movement().quantityAfter()).isEqualTo(7);
        assertThat(quantity(product)).isEqualTo(7);
        assertThat(movements(product, "ADJUSTMENT")).isEqualTo(2);
    }

    @Test
    void aPersistentConflictIsStillA409() throws Exception {
        long product = productWithStock(10);
        String email = "retry-" + UUID.randomUUID() + "@test.local";
        users.create(new CreateUserRequest("Retry", "Warehouse", email, null, "Secret123!", Role.WAREHOUSE));
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class)).build();
        String token = JsonPath.read(mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"%s\",\"password\":\"Secret123!\"}".formatted(email))).andReturn().getResponse()
                .getContentAsString(), "$.token");
        SecurityContextHolder.clearContext();
        StockReadInterference.interferences.set(100);
        StockReadInterference.reads.set(0);

        mvc.perform(post("/api/stock/adjustments").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"productId\":%d,\"quantityChange\":-2,\"reason\":\"Counted\"}".formatted(product)))
                .andExpect(status().isConflict());
        // Three attempts, each read of the row followed by another request taking a unit
        assertThat(StockReadInterference.reads.get()).isEqualTo(3);
        assertThat(quantity(product)).isEqualTo(7);
        assertThat(movements(product, "ADJUSTMENT")).isEqualTo(1);
    }

    private long productWithStock(int quantity) {
        String sku = "R-" + UUID.randomUUID().toString().substring(0, 8);
        long id = products.create(new ProductRequest("Retry " + sku, sku, null, null, new BigDecimal("5.00"), 1)).id();
        stock.applyAdjustment(id, quantity, "Opening stock");
        return id;
    }

    private long customer() {
        return users.create(new CreateUserRequest("Retry", "Customer", "retry-" + UUID.randomUUID() + "@test.local", null,
                "Customer123!", Role.CUSTOMER)).id();
    }

    private int quantity(long productId) {
        return jdbc.queryForObject("select quantity from stocks where product_id = ?", Integer.class, productId);
    }

    private long ordersOf(long customerId) {
        return jdbc.queryForObject("select count(*) from orders where customer_id = ?", Long.class, customerId);
    }

    private long movements(long productId, String type) {
        return jdbc.queryForObject("select count(*) from stock_movements where product_id = ? and type = ?", Long.class,
                productId, type);
    }

    private static void signInAs(Role role) {
        Jwt jwt = Jwt.withTokenValue("test").header("alg", "none").subject("1").claim("name", "Retry " + role.label()).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt,
                role.permissions().stream().map(p -> new SimpleGrantedAuthority(p.name())).toList()));
    }
}
