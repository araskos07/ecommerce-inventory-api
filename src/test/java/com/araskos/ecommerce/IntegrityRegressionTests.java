package com.araskos.ecommerce;

import com.araskos.ecommerce.user.Role;
import com.araskos.ecommerce.user.UserService;
import com.araskos.ecommerce.user.dto.CreateUserRequest;
import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Requests that are valid one by one but used to leave the data in a state the rest of the shop
 * cannot handle. Default approval rules apply (purchases over €2500 and adjustments over 15 units
 * by staff without approval rights wait for a manager).
 */
@SpringBootTest
class IntegrityRegressionTests {

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private UserService userService;

    @Autowired
    private JdbcTemplate jdbc;

    private MockMvc mvc;
    private String owner;
    private String manager;
    private String warehouse;
    private String sales;

    @BeforeEach
    void setUp() throws Exception {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
        owner = staff(Role.OWNER);
        manager = staff(Role.MANAGER);
        warehouse = staff(Role.WAREHOUSE);
        sales = staff(Role.SALES);
    }

    @Test
    void duplicateOrderLinesCannotAddUpToAnOverflowedQuantity() throws Exception {
        long productId = productWithStock(1);
        long customerId = customer();
        String line = "{\"productId\":%d,\"quantity\":%d}";
        call(sales, post("/api/orders", "{\"customerId\":%d,\"items\":[%s,%s,%s]}".formatted(customerId,
                line.formatted(productId, Integer.MAX_VALUE), line.formatted(productId, Integer.MAX_VALUE), line.formatted(productId, 3))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Quantity is too large"));
        assertThat(stockOf(productId)).isEqualTo(1);
    }

    @Test
    void categoryCannotBeMovedUnderItsOwnSubCategory() throws Exception {
        String n = UUID.randomUUID().toString().substring(0, 6);
        long top = idOf(call(manager, post("/api/categories", "{\"name\":\"Top %s\"}".formatted(n))).andExpect(status().isCreated()));
        long middle = idOf(call(manager, post("/api/categories", "{\"name\":\"Middle %s\",\"parentId\":%d}".formatted(n, top)))
                .andExpect(status().isCreated()));
        long bottom = idOf(call(manager, post("/api/categories", "{\"name\":\"Bottom %s\",\"parentId\":%d}".formatted(n, middle)))
                .andExpect(status().isCreated()));

        call(manager, put("/api/categories/" + top, "{\"name\":\"Top %s\",\"parentId\":%d}".formatted(n, bottom)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("A category cannot be moved under one of its own sub-categories"));
        assertThat(jdbc.queryForObject("select parent_category_id from categories where id = ?", Long.class, top)).isNull();
        // Moving a sub-category somewhere else in the tree still works
        call(manager, put("/api/categories/" + bottom, "{\"name\":\"Bottom %s\",\"parentId\":%d}".formatted(n, top)))
                .andExpect(status().isOk());
    }

    @Test
    void approvedAdjustmentIsRefusedWhenTheProductWasRemovedMeanwhile() throws Exception {
        long productId = productWithStock(10);
        long approvalId = ((Number) JsonPath.read(body(call(warehouse, post("/api/stock/adjustments",
                "{\"productId\":%d,\"quantityChange\":20,\"reason\":\"Found in the back room\"}".formatted(productId)))
                .andExpect(status().isCreated())), "$.approval.id")).longValue();
        call(manager, delete("/api/products/" + productId)).andExpect(status().isNoContent());

        call(owner, post("/api/approvals/" + approvalId + "/approve", "{}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("was removed after this request was made")));
        assertThat(stockOf(productId)).isEqualTo(10);
        call(owner, post("/api/approvals/" + approvalId + "/reject", "{}")).andExpect(status().isOk());
    }

    @Test
    void approvedPurchaseIsRefusedWhenAProductWasRemovedMeanwhile() throws Exception {
        long productId = productWithStock(0);
        long purchaseId = idOf(call(warehouse, post("/api/purchases", purchase(productId, 1, "3000.00", null)))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("PENDING_APPROVAL")));
        long approvalId = jdbc.queryForObject("select id from approval_requests where type = 'PURCHASE' and target_id = ?",
                Long.class, purchaseId);
        call(manager, delete("/api/products/" + productId)).andExpect(status().isNoContent());

        call(owner, post("/api/approvals/" + approvalId + "/approve", "{}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("was removed after this purchase was made")));
        assertThat(stockOf(productId)).isZero();
        call(owner, post("/api/approvals/" + approvalId + "/reject", "{}")).andExpect(status().isOk());
    }

    @Test
    void longestAllowedPurchaseNoteAlsoFitsWhenThePurchaseNeedsApproval() throws Exception {
        long productId = productWithStock(0);
        String note = "n".repeat(500);
        long purchaseId = idOf(call(warehouse, post("/api/purchases", purchase(productId, 1, "3000.00", note)))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("PENDING_APPROVAL")));
        assertThat(jdbc.queryForObject("select reason from approval_requests where type = 'PURCHASE' and target_id = ?",
                String.class, purchaseId)).isEqualTo(note);
    }

    @Test
    void customerStatsCountOnlyTheOrdersThatMakeUpTheLifetimeValue() throws Exception {
        long productId = productWithStock(5);
        long customerId = customer();
        String order = "{\"customerId\":%d,\"items\":[{\"productId\":%d,\"quantity\":1}]}".formatted(customerId, productId);
        call(sales, post("/api/orders", order)).andExpect(status().isCreated());
        long cancelled = idOf(call(sales, post("/api/orders", order)).andExpect(status().isCreated()));
        call(manager, post("/api/orders/" + cancelled + "/cancel", "{}")).andExpect(status().isOk());

        String stats = body(call(owner, get("/api/customers/stats")).andExpect(status().isOk()));
        String row = "$[?(@.customerId == %d)]".formatted(customerId);
        assertThat((java.util.List<Object>) JsonPath.read(stats, row + ".orders")).containsExactly(2);
        assertThat((java.util.List<Object>) JsonPath.read(stats, row + ".countedOrders")).containsExactly(1);
        assertThat((java.util.List<Object>) JsonPath.read(stats, row + ".spent")).containsExactly(10.0);
    }

    // ---------- helpers ----------

    private long productWithStock(int quantity) throws Exception {
        String sku = "I-" + UUID.randomUUID().toString().substring(0, 8);
        long id = idOf(call(owner, post("/api/products", "{\"name\":\"Item %s\",\"sku\":\"%s\",\"price\":10.00}".formatted(sku, sku)))
                .andExpect(status().isCreated()));
        if (quantity > 0) {
            call(manager, post("/api/purchases", purchase(id, quantity, "1.00", null))).andExpect(status().isCreated());
        }
        return id;
    }

    private long customer() throws Exception {
        return idOf(call(sales, post("/api/customers", "{\"firstName\":\"Some\",\"lastName\":\"Customer\",\"email\":\"%s\"}"
                .formatted(unique("customer")))).andExpect(status().isCreated()));
    }

    private static String purchase(long productId, int quantity, String unitCost, String note) {
        return "{\"supplierName\":\"Supplier\",%s\"items\":[{\"productId\":%d,\"quantity\":%d,\"unitCost\":%s}]}"
                .formatted(note == null ? "" : "\"note\":\"" + note + "\",", productId, quantity, unitCost);
    }

    private int stockOf(long productId) {
        return jdbc.queryForObject("select quantity from stocks where product_id = ?", Integer.class, productId);
    }

    private String staff(Role role) throws Exception {
        String email = unique(role.name().toLowerCase(java.util.Locale.ROOT));
        userService.create(new CreateUserRequest("Test", role.label(), email, null, "Secret123!", role));
        String body = mvc.perform(post("/api/auth/login", "{\"email\":\"%s\",\"password\":\"Secret123!\"}".formatted(email)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.token");
    }

    private static String unique(String prefix) {
        return prefix + "-" + UUID.randomUUID().toString().substring(0, 8) + "@test.local";
    }

    private static long idOf(ResultActions result) throws Exception {
        return ((Number) JsonPath.read(result.andReturn().getResponse().getContentAsString(), "$.id")).longValue();
    }

    private ResultActions call(String token, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header("Authorization", "Bearer " + token));
    }

    private static String body(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString();
    }

    private static MockHttpServletRequestBuilder get(String url) {
        return org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(url);
    }

    private static MockHttpServletRequestBuilder delete(String url) {
        return org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete(url);
    }

    private static MockHttpServletRequestBuilder put(String url, String json) {
        return org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(url)
                .contentType(MediaType.APPLICATION_JSON).content(json);
    }

    private static MockHttpServletRequestBuilder post(String url, String json) {
        return org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(url)
                .contentType(MediaType.APPLICATION_JSON).content(json);
    }
}
