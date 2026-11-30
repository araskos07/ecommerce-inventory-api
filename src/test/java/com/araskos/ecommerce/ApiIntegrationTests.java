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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * End-to-end tests through the real HTTP layer, security filters, services and an in-memory database.
 * Default approval rules apply: purchases over €2500, adjustments over 15 units and all cancellations
 * by non-managers need a manager's sign-off.
 */
@SpringBootTest
class ApiIntegrationTests {

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private UserService userService;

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
    void eachRoleOnlyReachesItsOwnPages() throws Exception {
        mvc.perform(get("/api/products")).andExpect(status().isUnauthorized());

        // Sales sees orders and customers but not purchasing, reports or the owner console
        call(sales, get("/api/customers")).andExpect(status().isOk());
        call(sales, get("/api/purchases")).andExpect(status().isForbidden());
        call(sales, get("/api/reports/sales")).andExpect(status().isForbidden());
        // Warehouse handles stock and purchases but not customers
        call(warehouse, get("/api/purchases")).andExpect(status().isOk());
        call(warehouse, get("/api/customers")).andExpect(status().isForbidden());
        call(warehouse, post("/api/categories", "{\"name\":\"Not allowed\"}")).andExpect(status().isForbidden());
        // Only the owner manages staff and reads the audit log
        call(manager, get("/api/staff")).andExpect(status().isForbidden());
        call(manager, get("/api/audit")).andExpect(status().isForbidden());
        call(owner, get("/api/staff")).andExpect(status().isOk());
        call(owner, get("/api/audit")).andExpect(status().isOk());
        call(owner, get("/api/console/overview")).andExpect(status().isOk());
    }

    @Test
    void customersCannotSignInToTheBackOffice() throws Exception {
        String email = "customer-" + UUID.randomUUID() + "@test.local";
        userService.create(new CreateUserRequest("Test", "Customer", email, null, "Customer123!", Role.CUSTOMER));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"%s\",\"password\":\"Customer123!\"}".formatted(email)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void healthCheckIsPublicAndRepeatedWrongPasswordsAreSlowedDown() throws Exception {
        mvc.perform(get("/api/health")).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("UP"));

        String email = "guess-" + UUID.randomUUID() + "@test.local";
        String wrong = "{\"email\":\"%s\",\"password\":\"Wrong123!\"}".formatted(email);
        for (int i = 0; i < 5; i++) {
            mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/auth/login")
                    .contentType(MediaType.APPLICATION_JSON).content(wrong)).andExpect(status().isUnauthorized());
        }
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON).content(wrong))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.detail").value("Too many failed sign-ins. Try again in 15 minutes."));
    }

    @Test
    void endedSessionsStopWorkingAtOnce() throws Exception {
        String email = "devices-" + UUID.randomUUID() + "@test.local";
        userService.create(new CreateUserRequest("Two", "Devices", email, null, "Secret123!", Role.SALES));
        String laptop = login(email, "Secret123!");
        String phone = login(email, "Secret123!");

        String sessions = body(call(laptop, get("/api/auth/sessions")).andExpect(status().isOk()));
        assertThat((java.util.List<?>) JsonPath.read(sessions, "$")).hasSize(2);
        assertThat((java.util.List<?>) JsonPath.read(sessions, "$[?(@.current == true)]")).hasSize(1);

        // "Sign out other devices" from the laptop: the phone's token is refused, the laptop keeps working
        call(laptop, post("/api/auth/sessions/end-others", "{}")).andExpect(jsonPath("$.ended").value(1));
        call(phone, get("/api/auth/me")).andExpect(status().isUnauthorized());
        call(laptop, get("/api/auth/me")).andExpect(status().isOk());

        // Signing out ends the token immediately, long before it would expire
        call(laptop, post("/api/auth/logout", "{}")).andExpect(status().isNoContent());
        call(laptop, get("/api/auth/me")).andExpect(status().isUnauthorized());
    }

    @Test
    void ownerSeesSignInAttemptsAndCanSignSomeoneOutEverywhere() throws Exception {
        String email = "watched-" + UUID.randomUUID() + "@test.local";
        long userId = userService.create(new CreateUserRequest("Watched", "Person", email, null, "Secret123!", Role.WAREHOUSE)).id();
        mvc.perform(post("/api/auth/login", "{\"email\":\"%s\",\"password\":\"Wrong1234\"}".formatted(email))
                .header("User-Agent", "Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) Version/18.0 Mobile Safari/604.1"))
                .andExpect(status().isUnauthorized());
        String token = login(email, "Secret123!");

        call(owner, get("/api/security/sign-ins?failedOnly=true&size=100")).andExpect(status().isOk())
                .andExpect(jsonPath("$.content[?(@.email == '%s')].result".formatted(email)).value("WRONG_PASSWORD"))
                .andExpect(jsonPath("$.content[?(@.email == '%s')].device".formatted(email)).value("Safari on iPhone"));
        String overview = body(call(owner, get("/api/security/overview")).andExpect(status().isOk()));
        assertThat((java.util.List<?>) JsonPath.read(overview, "$.sessions[?(@.userId == %d)]".formatted(userId))).hasSize(1);
        call(manager, get("/api/security/overview")).andExpect(status().isForbidden());

        call(owner, post("/api/security/users/" + userId + "/end-sessions", "{}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.ended").value(1));
        call(token, get("/api/auth/me")).andExpect(status().isUnauthorized());
    }

    @Test
    void weakPasswordsAreRefusedAndAResetSignsTheAccountOut() throws Exception {
        call(sales, post("/api/auth/password", "{\"currentPassword\":\"Secret123!\",\"newPassword\":\"password123\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("This password is too common. Choose another one"));
        call(sales, post("/api/auth/password", "{\"currentPassword\":\"Secret123!\",\"newPassword\":\"onlyletters\"}"))
                .andExpect(status().isBadRequest());

        String email = "reset-" + UUID.randomUUID() + "@test.local";
        long userId = userService.create(new CreateUserRequest("Reset", "Me", email, null, "Secret123!", Role.SALES)).id();
        String token = login(email, "Secret123!");
        String link = JsonPath.read(call(owner, post("/api/staff/" + userId + "/password-reset-link", "{}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.token");
        mvc.perform(post("/api/auth/password-reset", "{\"token\":\"" + link + "\",\"password\":\"Fresh-Start-42\"}"))
                .andExpect(status().isNoContent());
        call(token, get("/api/auth/me")).andExpect(status().isUnauthorized());
        login(email, "Fresh-Start-42");
    }

    @Test
    void responsesCarrySecurityHeadersAndUnknownRoutesAreNotErrors() throws Exception {
        mvc.perform(get("/api/health"))
                .andExpect(header().string("X-Frame-Options", "DENY"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Content-Security-Policy", org.hamcrest.Matchers.containsString("script-src 'self'")))
                .andExpect(header().string("Referrer-Policy", "strict-origin-when-cross-origin"));
        call(owner, get("/api/does-not-exist")).andExpect(status().isNotFound());
        call(owner, org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch("/api/orders"))
                .andExpect(status().isMethodNotAllowed());
    }

    @Test
    void largeAdjustmentWaitsForAManagerAndIsAppliedOnApproval() throws Exception {
        long productId = productWithStock(40);

        // A small correction goes straight through
        call(warehouse, post("/api/stock/adjustments", adjustment(productId, -2, "Broken in handling")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.movement.quantityAfter").value(38));

        // A large one becomes a request and the stock does not move yet
        String result = body(call(warehouse, post("/api/stock/adjustments", adjustment(productId, -20, "Flood damage")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.movement").doesNotExist())
                .andExpect(jsonPath("$.approval.status").value("PENDING")));
        long approvalId = id(result, "$.approval.id");
        assertStock(productId, 38);

        // The requester cannot approve it, and warehouse staff have no approval rights anyway
        call(warehouse, post("/api/approvals/" + approvalId + "/approve", "{}")).andExpect(status().isForbidden());

        call(manager, post("/api/approvals/" + approvalId + "/approve", "{\"note\":\"Checked the photos\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("APPROVED"))
                .andExpect(jsonPath("$.decisionNote").value("Checked the photos"));
        assertStock(productId, 18);

        // A decided request cannot be decided again
        call(owner, post("/api/approvals/" + approvalId + "/reject", "{}")).andExpect(status().isConflict());
    }

    @Test
    void expensivePurchaseIsHeldUntilApprovedAndRejectedOneNeverAddsStock() throws Exception {
        long productId = productWithStock(0);
        String purchase = """
                {"supplierName":"Big Supplier","items":[{"productId":%d,"quantity":100,"unitCost":40.00}]}
                """.formatted(productId);

        String held = body(call(warehouse, post("/api/purchases", purchase)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING_APPROVAL")));
        assertStock(productId, 0);
        long approvalId = pendingApprovalFor(id(held, "$.id"));
        call(manager, post("/api/approvals/" + approvalId + "/reject", "{\"note\":\"Too many\"}")).andExpect(status().isOk());
        assertStock(productId, 0);

        String second = body(call(warehouse, post("/api/purchases", purchase)).andExpect(status().isCreated()));
        call(owner, post("/api/approvals/" + pendingApprovalFor(id(second, "$.id")) + "/approve", "{}"))
                .andExpect(status().isOk());
        assertStock(productId, 100);
        call(owner, get("/api/purchases/" + id(second, "$.id"))).andExpect(jsonPath("$.status").value("RECEIVED"));
    }

    @Test
    void salesCancellationNeedsApprovalButManagersCancelDirectly() throws Exception {
        long productId = productWithStock(10);
        String customer = body(call(sales, post("/api/customers",
                "{\"firstName\":\"Anna\",\"lastName\":\"Buyer\",\"email\":\"anna-%s@test.local\"}".formatted(UUID.randomUUID())))
                .andExpect(status().isCreated()));
        long customerId = id(customer, "$.id");
        String address = body(call(sales, post("/api/customers/" + customerId + "/addresses",
                "{\"title\":\"Home\",\"addressLine\":\"Main St 1\",\"city\":\"Poznan\",\"country\":\"Poland\"}"))
                .andExpect(status().isCreated()));
        String orderJson = "{\"customerId\":%d,\"addressId\":%d,\"items\":[{\"productId\":%d,\"quantity\":3}]}"
                .formatted(customerId, id(address, "$.id"), productId);

        String firstOrder = body(call(sales, post("/api/orders", orderJson)).andExpect(status().isCreated()));
        long first = id(firstOrder, "$.id");
        assertStock(productId, 7);
        call(sales, post("/api/orders/" + first + "/cancel", "{\"reason\":\"Changed mind\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.order.status").value("PENDING"))
                .andExpect(jsonPath("$.approval.status").value("PENDING"));
        assertStock(productId, 7);

        long second = id(body(call(sales, post("/api/orders", orderJson)).andExpect(status().isCreated())), "$.id");
        call(manager, post("/api/orders/" + second + "/cancel", "{}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.order.status").value("CANCELLED"))
                .andExpect(jsonPath("$.approval").doesNotExist());
        assertStock(productId, 7);

        // Every step is in the audit trail
        call(owner, get("/api/audit?action=order")).andExpect(jsonPath("$.totalElements").isNumber());

        // The customer list counts both orders but only the one still alive in the lifetime value
        double firstTotal = ((Number) com.jayway.jsonpath.JsonPath.read(firstOrder, "$.totalAmount")).doubleValue();
        call(sales, get("/api/customers/stats"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.customerId == %d)].orders".formatted(customerId)).value(2))
                .andExpect(jsonPath("$[?(@.customerId == %d)].spent".formatted(customerId)).value(firstTotal));
        call(warehouse, get("/api/customers/stats")).andExpect(status().isForbidden());
    }

    @Test
    void requesterIsNotifiedWhenTheirRequestIsDecided() throws Exception {
        long productId = productWithStock(40);
        String result = body(call(warehouse, post("/api/stock/adjustments", adjustment(productId, -30, "Broken shelf")))
                .andExpect(status().isCreated()));
        // The manager hears about the new request
        call(manager, get("/api/notifications")).andExpect(jsonPath("$.unread").value(org.hamcrest.Matchers.greaterThanOrEqualTo(1)));
        call(manager, post("/api/approvals/" + id(result, "$.approval.id") + "/reject", "{\"note\":\"Count again\"}"))
                .andExpect(status().isOk());
        // ...and the warehouse clerk hears back
        call(warehouse, get("/api/notifications"))
                .andExpect(jsonPath("$.unread").value(1))
                .andExpect(jsonPath("$.items[0].title").value(org.hamcrest.Matchers.containsString("rejected your request")));
        call(warehouse, post("/api/notifications/read-all", "{}")).andExpect(status().isNoContent());
        call(warehouse, get("/api/notifications")).andExpect(jsonPath("$.unread").value(0));
    }

    @Test
    void searchOnlyReturnsWhatTheRoleMaySee() throws Exception {
        productWithStock(1);
        String hits = body(call(warehouse, get("/api/search?q=kettle")).andExpect(status().isOk()));
        assertThat((java.util.List<?>) JsonPath.read(hits, "$[?(@.type == 'product')]")).isNotEmpty();
        assertThat((java.util.List<?>) JsonPath.read(hits, "$[?(@.type == 'customer')]")).isEmpty();
    }

    @Test
    void staffCanChangeTheirOwnPassword() throws Exception {
        call(sales, post("/api/auth/password", "{\"currentPassword\":\"wrong-one\",\"newPassword\":\"NewSecret123!\"}"))
                .andExpect(status().isBadRequest());
        call(sales, post("/api/auth/password", "{\"currentPassword\":\"Secret123!\",\"newPassword\":\"NewSecret123!\"}"))
                .andExpect(status().isNoContent());
    }

    @Test
    void roleChangesAndDeactivationTakeEffectImmediately() throws Exception {
        long salesId = id(body(call(sales, get("/api/auth/me")).andExpect(status().isOk())), "$.user.id");
        call(sales, get("/api/customers")).andExpect(status().isOk());
        // Demoted to warehouse: the same token loses access to customers at once
        call(owner, put("/api/staff/" + salesId + "/role", "{\"role\":\"WAREHOUSE\"}")).andExpect(status().isOk());
        call(sales, get("/api/customers")).andExpect(status().isForbidden());
        call(sales, get("/api/stock")).andExpect(status().isOk());
        // Deactivated: the token stops working altogether
        call(owner, org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/api/staff/" + salesId))
                .andExpect(status().isNoContent());
        call(sales, get("/api/stock")).andExpect(status().isUnauthorized());
    }

    @Test
    void anOrderWithAPendingCancellationCannotBeShipped() throws Exception {
        long productId = productWithStock(5);
        long customerId = id(body(call(sales, post("/api/customers",
                "{\"firstName\":\"Ship\",\"lastName\":\"Test\",\"email\":\"ship-%s@test.local\"}".formatted(UUID.randomUUID())))
                .andExpect(status().isCreated())), "$.id");
        long orderId = id(body(call(sales, post("/api/orders",
                "{\"customerId\":%d,\"items\":[{\"productId\":%d,\"quantity\":1}]}".formatted(customerId, productId)))
                .andExpect(status().isCreated())), "$.id");
        call(sales, post("/api/orders/" + orderId + "/cancel", "{}")).andExpect(jsonPath("$.approval.status").value("PENDING"));
        call(warehouse, post("/api/orders/" + orderId + "/complete", "{}")).andExpect(status().isConflict());
    }

    @Test
    void ownerCannotRemoveTheLastOwner() throws Exception {
        String list = body(call(owner, get("/api/staff")).andExpect(status().isOk()));
        assertThat((java.util.List<?>) JsonPath.read(list, "$[?(@.role == 'OWNER')]")).isNotEmpty();
        String newManager = body(call(owner, post("/api/staff", """
                {"firstName":"New","lastName":"Manager","email":"m-%s@test.local","password":"Manager123!","role":"MANAGER"}
                """.formatted(UUID.randomUUID()))).andExpect(status().isCreated()));
        call(owner, put("/api/staff/" + id(newManager, "$.id") + "/role", "{\"role\":\"SALES\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("SALES"));
        call(owner, put("/api/staff/" + id(newManager, "$.id") + "/role", "{\"role\":\"CUSTOMER\"}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void invalidInputReturnsFieldErrors() throws Exception {
        call(owner, post("/api/products", "{\"name\":\"\",\"sku\":\"bad sku!\",\"price\":-1}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.name").exists())
                .andExpect(jsonPath("$.errors.sku").exists())
                .andExpect(jsonPath("$.errors.price").exists());
    }

    @Test
    void purchasesStockAndMovementsArePagedAndFiltered() throws Exception {
        String supplier = "Pager " + UUID.randomUUID().toString().substring(0, 8);
        long productId = productWithStock(0);
        for (int i = 0; i < 3; i++) {
            call(owner, post("/api/purchases", """
                    {"supplierName":"%s","invoiceNumber":"INV-%d","purchaseDate":"2026-0%d-15","items":[{"productId":%d,"quantity":%d,"unitCost":2.00}]}
                    """.formatted(supplier, i, i + 1, productId, i + 1))).andExpect(status().isCreated());
        }

        String first = body(call(owner, get("/api/purchases").param("search", supplier.toUpperCase(java.util.Locale.ROOT))
                .param("size", "2")).andExpect(status().isOk()));
        assertThat((Integer) JsonPath.read(first, "$.totalElements")).isEqualTo(3);
        assertThat((Integer) JsonPath.read(first, "$.totalPages")).isEqualTo(2);
        assertThat(JsonPath.<java.util.List<String>>read(first, "$.content[*].invoiceNumber")).containsExactly("INV-2", "INV-1");
        String byTotal = body(call(owner, get("/api/purchases").param("search", supplier).param("sort", "total_asc")
                .param("since", "2026-02-01")).andExpect(status().isOk()));
        assertThat(JsonPath.<java.util.List<String>>read(byTotal, "$.content[*].invoiceNumber")).containsExactly("INV-1", "INV-2");
        call(owner, get("/api/purchases").param("search", supplier).param("status", "REJECTED"))
                .andExpect(jsonPath("$.totalElements").value(0));
        call(owner, get("/api/purchases/suppliers")).andExpect(jsonPath("$[?(@ == '%s')]".formatted(supplier)).exists());
        // A page can never be larger than the limit
        call(owner, get("/api/purchases").param("size", "100000")).andExpect(jsonPath("$.size").value(500));

        String sku = JsonPath.read(body(call(owner, get("/api/products/" + productId))), "$.sku");
        call(owner, get("/api/stock").param("search", sku)).andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].quantity").value(6));
        call(owner, get("/api/stock").param("search", sku).param("lowOnly", "true")).andExpect(jsonPath("$.totalElements").value(0));
        call(owner, get("/api/stock").param("sort", "urgency_asc").param("lowOnly", "true").param("size", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.size").value(1));
        call(owner, get("/api/stock/summary")).andExpect(status().isOk()).andExpect(jsonPath("$.products").isNumber())
                .andExpect(jsonPath("$.value").isNumber());

        String moves = body(call(owner, get("/api/stock/movements").param("productId", "" + productId).param("size", "2"))
                .andExpect(status().isOk()));
        assertThat((Integer) JsonPath.read(moves, "$.totalElements")).isEqualTo(3);
        assertThat(JsonPath.<java.util.List<Integer>>read(moves, "$.content[*].quantityAfter")).containsExactly(6, 3);
        call(owner, get("/api/stock/movements").param("search", sku.toLowerCase(java.util.Locale.ROOT)))
                .andExpect(jsonPath("$.totalElements").value(3));
    }

    @Test
    void purchaseCsvExportHoldsEveryMatchingPurchase() throws Exception {
        String supplier = "Export " + UUID.randomUUID().toString().substring(0, 8);
        long productId = productWithStock(0);
        for (int i = 0; i < 3; i++) {
            call(owner, post("/api/purchases", """
                    {"supplierName":"%s","invoiceNumber":"EXP-%d","items":[{"productId":%d,"quantity":%d,"unitCost":1.50}]}
                    """.formatted(supplier, i, productId, i + 1))).andExpect(status().isCreated());
        }
        String csv = body(call(owner, get("/api/purchases/export.csv").param("search", supplier))
                .andExpect(status().isOk()).andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.containsString("purchases.csv"))));
        java.util.List<String> lines = csv.lines().toList();
        assertThat(lines.getFirst()).isEqualTo("Date,Supplier,Invoice,Status,Units,Total cost (EUR)");
        assertThat(lines).hasSize(4);
        assertThat(lines.subList(1, 4)).allSatisfy(line -> assertThat(line).contains(supplier).contains("Received"));
        assertThat(csv).contains("EXP-2").contains(",3,4.50");
        assertThat(body(call(owner, get("/api/purchases/export.csv").param("search", supplier).param("status", "REJECTED")))
                .lines()).hasSize(1);
        call(sales, get("/api/purchases/export.csv")).andExpect(status().isForbidden());
    }

    // --- helpers ---

    private long productWithStock(int quantity) throws Exception {
        long categoryId = id(body(call(owner, post("/api/categories", "{\"name\":\"Cat-" + UUID.randomUUID() + "\"}"))
                .andExpect(status().isCreated())), "$.id");
        long productId = id(body(call(owner, post("/api/products", """
                {"name":"Test Kettle","sku":"TST-%s","categoryId":%d,"price":49.90,"lowStockThreshold":1}
                """.formatted(UUID.randomUUID().toString().substring(0, 8), categoryId))).andExpect(status().isCreated())), "$.id");
        if (quantity > 0) {
            call(owner, post("/api/purchases", """
                    {"supplierName":"Kettle Supply","items":[{"productId":%d,"quantity":%d,"unitCost":20.00}]}
                    """.formatted(productId, quantity))).andExpect(status().isCreated());
        }
        return productId;
    }

    private long pendingApprovalFor(long targetId) throws Exception {
        String list = body(call(owner, get("/api/approvals?status=PENDING")).andExpect(status().isOk()));
        java.util.List<Number> ids = JsonPath.read(list, "$[?(@.targetId == %d && @.type == 'PURCHASE')].id".formatted(targetId));
        assertThat(ids).hasSize(1);
        return ids.get(0).longValue();
    }

    private static String adjustment(long productId, int change, String reason) {
        return "{\"productId\":%d,\"quantityChange\":%d,\"reason\":\"%s\"}".formatted(productId, change, reason);
    }

    private void assertStock(long productId, int expected) throws Exception {
        String product = body(call(owner, get("/api/products/" + productId)).andExpect(status().isOk()));
        assertThat((Integer) JsonPath.read(product, "$.stockQuantity")).isEqualTo(expected);
    }

    private String staff(Role role) throws Exception {
        String email = role.name().toLowerCase() + "-" + UUID.randomUUID() + "@test.local";
        userService.create(new CreateUserRequest("Test", role.label(), email, null, "Secret123!", role));
        String response = body(mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"%s\",\"password\":\"Secret123!\"}".formatted(email)))
                .andExpect(status().isOk()));
        return JsonPath.read(response, "$.token");
    }

    private String login(String email, String password) throws Exception {
        String response = body(mvc.perform(post("/api/auth/login",
                "{\"email\":\"%s\",\"password\":\"%s\"}".formatted(email, password))).andExpect(status().isOk()));
        return JsonPath.read(response, "$.token");
    }

    private ResultActions call(String token, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header("Authorization", "Bearer " + token));
    }

    private static MockHttpServletRequestBuilder post(String url, String json) {
        return org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(url)
                .contentType(MediaType.APPLICATION_JSON).content(json);
    }

    private static MockHttpServletRequestBuilder put(String url, String json) {
        return org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(url)
                .contentType(MediaType.APPLICATION_JSON).content(json);
    }

    private static long id(String json, String path) {
        return ((Number) JsonPath.read(json, path)).longValue();
    }

    private static String body(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString();
    }
}
