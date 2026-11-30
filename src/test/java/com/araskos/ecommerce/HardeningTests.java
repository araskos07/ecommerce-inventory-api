package com.araskos.ecommerce;

import com.araskos.ecommerce.address.Address;
import com.araskos.ecommerce.address.AddressRepository;
import com.araskos.ecommerce.audit.AuditLog;
import com.araskos.ecommerce.audit.AuditLogRepository;
import com.araskos.ecommerce.auth.LoginThrottle;
import com.araskos.ecommerce.common.BusinessException;
import com.araskos.ecommerce.common.TooManyAttemptsException;
import com.araskos.ecommerce.config.DemoGuard;
import com.araskos.ecommerce.file.ImageStorageService;
import com.araskos.ecommerce.user.Role;
import com.araskos.ecommerce.user.User;
import com.araskos.ecommerce.user.UserRepository;
import com.araskos.ecommerce.user.UserService;
import com.araskos.ecommerce.user.dto.CreateUserRequest;
import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
class HardeningTests {
    @Autowired private WebApplicationContext context;
    @Autowired private UserService userService;
    @Autowired private UserRepository users;
    @Autowired private AddressRepository addresses;
    @Autowired private AuditLogRepository auditLogs;
    @Autowired private ImageStorageService imageStorage;

    private MockMvc mvc;
    private String owner;
    private String manager;
    private String warehouse;
    private String sales;

    @BeforeEach
    void setUp() throws Exception {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class)).build();
        owner = staff(Role.OWNER);
        manager = staff(Role.MANAGER);
        warehouse = staff(Role.WAREHOUSE);
        sales = staff(Role.SALES);
    }

    @Test
    void largePurchaseLinesNeedApprovalEvenAtZeroOrLowCost() throws Exception {
        long product = product();
        for (String cost : List.of("0", "0.01")) {
            long purchase = id(call(warehouse, post("/api/purchases", purchase(product, 16, cost, "Supply")))
                    .andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("PENDING_APPROVAL")), "$.id");
            assertStock(product, 0);
            long approval = pendingPurchase(purchase);
            call(manager, post("/api/approvals/" + approval + "/approve", "{}"))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("APPROVED"));
            assertStock(product, 16);
            // Use a fresh product so each pending purchase must leave stock untouched.
            product = product();
        }
    }

    @Test
    void purchaseApprovalRetainsQuantityAndMoneyBoundariesAndManagerExemption() throws Exception {
        // Each purchase goes to its own supplier, so only the single-action limits apply here (ADR 0009)
        long product = product();
        call(warehouse, post("/api/purchases", purchase(product, 15, "0", "Supply A")))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("RECEIVED"));
        assertStock(product, 15);
        call(warehouse, post("/api/purchases", purchase(product, 1, "2500", "Supply B")))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("RECEIVED"));
        call(warehouse, post("/api/purchases", purchase(product, 1, "2500.01", "Supply C")))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("PENDING_APPROVAL"));
        assertStock(product, 16);
        call(manager, post("/api/purchases", purchase(product, 16, "3000", "Supply")))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("RECEIVED"));
        assertStock(product, 32);
        long other = product();
        call(warehouse, post("/api/purchases", """
                {"supplierName":"Supply D","items":[{"productId":%d,"quantity":1,"unitCost":0},
                {"productId":%d,"quantity":16,"unitCost":0}]}
                """.formatted(product, other)))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("PENDING_APPROVAL"));
        assertStock(product, 32);
        assertStock(other, 0);
    }

    @Test
    void quantitiesSplitOverSeveralLinesOfOneProductStillNeedApproval() throws Exception {
        long product = product();
        call(warehouse, post("/api/purchases", """
                {"supplierName":"Supply","items":[{"productId":%d,"quantity":15,"unitCost":0},
                {"productId":%d,"quantity":15,"unitCost":0}]}
                """.formatted(product, product)))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("PENDING_APPROVAL"));
        assertStock(product, 0);
    }

    @Test
    void failedSignInsLockOnlyTheEmailAndClientPair() throws Exception {
        String email = unique("victim");
        userService.create(new CreateUserRequest("Test", "Staff", email, null, "Secret123!", Role.SALES));
        String attacker = clientIp();
        String victim = clientIp();
        for (int i = 0; i < 5; i++) login(email, "Wrong123!", attacker).andExpect(status().isUnauthorized());
        login(email.toUpperCase(Locale.ROOT), "Secret123!", attacker).andExpect(status().isTooManyRequests());
        login(email, "Secret123!", victim).andExpect(status().isOk());
        login(email, "Secret123!", attacker).andExpect(status().isTooManyRequests());
    }

    @Test
    void clientLimitStillAppliesAcrossDifferentAccounts() throws Exception {
        String ip = clientIp();
        for (int i = 0; i < 20; i++) login(unique("unknown"), "Wrong123!", ip).andExpect(status().isUnauthorized());
        login(unique("unknown"), "Wrong123!", ip).andExpect(status().isTooManyRequests());
        login(unique("unknown"), "Wrong123!", clientIp()).andExpect(status().isUnauthorized());
    }

    @Test
    @ResourceLock("java.util.Locale.default")
    void identifiersAndThrottleKeysAreStableUnderTurkishLocale() throws Exception {
        Locale previous = Locale.getDefault();
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"));
            LoginThrottle throttle = new LoginThrottle();
            for (int i = 0; i < 5; i++) throttle.failed(" I@EXAMPLE.COM ", "192.0.2.1");
            assertThatThrownBy(() -> throttle.check("i@example.com", "192.0.2.1"))
                    .isInstanceOf(TooManyAttemptsException.class);
            assertThatCode(() -> throttle.check("i@example.com", "192.0.2.2")).doesNotThrowAnyException();
            throttle.succeeded("i@example.com", "192.0.2.1");
            assertThatCode(() -> throttle.check("I@EXAMPLE.COM", "192.0.2.1")).doesNotThrowAnyException();
            String email = "I-" + UUID.randomUUID() + "@EXAMPLE.COM";
            assertThat(userService.create(new CreateUserRequest("Test", "Staff", email, null, "Secret123!", Role.SALES)).email())
                    .isEqualTo(email.toLowerCase(Locale.ROOT));
            User demo = new User();
            demo.setEmail("ADMIN@ECOMMERCE.LOCAL");
            assertThatThrownBy(() -> new DemoGuard(true).protect(demo)).isInstanceOf(BusinessException.class);
            long product = product();
            call(owner, put("/api/products/" + product, productBody("indigo", "indigo-" + UUID.randomUUID().toString().substring(0, 8))))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.sku").value(org.hamcrest.Matchers.startsWith("INDIGO-")));
            List<Number> found = JsonPath.read(body(call(owner, get("/api/products").param("search", "INDIGO"))
                    .andExpect(status().isOk())), "$.content[*].id");
            assertThat(found.stream().map(Number::longValue).toList()).contains(product);
        } finally {
            Locale.setDefault(previous);
        }
    }

    @Test
    void addressOperationsHideStaffAndDeletedCustomersIncludingExistingAddresses() throws Exception {
        for (Role role : Role.values()) {
            long userId = userService.create(new CreateUserRequest("Test", "Target", unique("address"), null,
                    role.isStaff() ? "Secret123!" : null, role)).id();
            long addressId = seedAddress(userId);
            if (role == Role.CUSTOMER) userService.deleteCustomer(userId);
            assertAddressUnavailable(userId, addressId);
        }
    }

    @Test
    void oversizedDecisionNotesAndCancellationReasonsLeaveStateUnchanged() throws Exception {
        long product = product();
        long approval = id(call(warehouse, post("/api/stock/adjustments", adjustment(product, 16, "Count")))
                .andExpect(status().isCreated()), "$.approval.id");
        for (String action : List.of("approve", "reject")) {
            call(manager, post("/api/approvals/" + approval + "/" + action, "{\"note\":\"" + "N".repeat(301) + "\"}"))
                    .andExpect(status().isBadRequest());
        }
        assertStock(product, 0);
        call(manager, post("/api/approvals/" + approval + "/approve", "{\"note\":\"" + "N".repeat(300) + "\"}"))
                .andExpect(status().isOk());
        long customer = customer();
        long order = id(call(sales, post("/api/orders", "{\"customerId\":%d,\"items\":[{\"productId\":%d,\"quantity\":1}]}"
                .formatted(customer, product))).andExpect(status().isCreated()), "$.id");
        call(manager, post("/api/orders/" + order + "/cancel", "{\"reason\":\"" + "R".repeat(301) + "\"}"))
                .andExpect(status().isBadRequest());
        assertStock(product, 15);
        call(owner, get("/api/orders/" + order)).andExpect(jsonPath("$.status").value("PENDING"));
        call(manager, post("/api/orders/" + order + "/cancel", "{\"reason\":\"" + "R".repeat(300) + "\"}"))
                .andExpect(status().isOk());
        assertStock(product, 16);
    }

    @Test
    void unsupportedAndUnreadableImageSignaturesReturnClientErrors() throws Exception {
        long product = product();
        for (String content : List.of("<svg onload='alert(1)'/>", "<html>bad</html>", "x")) {
            call(owner, multipart("/api/products/" + product + "/image")
                    .file(new MockMultipartFile("file", "image.png", "image/png", content.getBytes(StandardCharsets.UTF_8))))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.detail").value("Only JPG, PNG and WebP images are supported"));
        }
        MockMultipartFile unreadable = new MockMultipartFile("file", "x.png", "image/png", new byte[]{1}) {
            @Override public java.io.InputStream getInputStream() throws IOException { throw new IOException("Unreadable"); }
        };
        assertThatThrownBy(() -> imageStorage.storeProductImage(product, unreadable))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("Only JPG, PNG and WebP images are supported");
        call(owner, multipart("/api/products/" + product + "/image").file(unreadable))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("Only JPG, PNG and WebP images are supported"));
        call(owner, get("/api/products/" + product)).andExpect(jsonPath("$.imageUrl").isEmpty());
    }

    @Test
    void supportedImagesAreServedWithSafeNamesAndHeaders() throws Exception {
        long product = product();
        String url = JsonPath.read(body(call(owner, multipart("/api/products/" + product + "/image")
                .file(image())).andExpect(status().isOk())), "$.imageUrl");
        try {
            assertThat(url).matches("/uploads/products/" + product + "-[0-9a-f]{8}\\.png");
            mvc.perform(get(url)).andExpect(status().isOk()).andExpect(content().contentTypeCompatibleWith("image/png"))
                    .andExpect(header().string("X-Content-Type-Options", "nosniff"));
        } finally {
            call(owner, delete("/api/products/" + product + "/image")).andExpect(status().isOk());
        }
    }

    @Test
    void productEditsAndImageChangesAreAudited() throws Exception {
        long product = product();
        call(owner, put("/api/products/" + product, productBody("Updated", "SKU-" + UUID.randomUUID())))
                .andExpect(status().isOk());
        call(owner, multipart("/api/products/" + product + "/image").file(image())).andExpect(status().isOk());
        call(owner, delete("/api/products/" + product + "/image")).andExpect(status().isOk());
        assertAudit("Product", product, "product.update", "product.image.set", "product.image.remove");
    }

    @Test
    void addressChangesAreAuditedAndRemainAvailableForActiveCustomers() throws Exception {
        long customer = customer();
        String path = "/api/customers/" + customer + "/addresses";
        long address = id(call(sales, post(path, addressBody())).andExpect(status().isCreated()), "$.id");
        call(sales, get(path)).andExpect(status().isOk()).andExpect(jsonPath("$[0].id").value(address));
        call(sales, put(path + "/" + address, addressBody())).andExpect(status().isOk());
        call(sales, delete(path + "/" + address)).andExpect(status().isNoContent());
        call(sales, get(path)).andExpect(status().isOk()).andExpect(jsonPath("$").isEmpty());
        assertAudit("Address", address, "address.create", "address.update", "address.delete");
    }

    @Test
    void signOutAndSignOutOfOtherDevicesAreAudited() throws Exception {
        String email = unique("sessions");
        long user = userService.create(new CreateUserRequest("Test", "Staff", email, null, "Secret123!", Role.SALES)).id();
        String first = token(login(email, "Secret123!", clientIp()));
        String second = token(login(email, "Secret123!", clientIp()));
        call(first, post("/api/auth/sessions/end-others", "{}")).andExpect(status().isOk()).andExpect(jsonPath("$.ended").value(1));
        call(second, get("/api/auth/me")).andExpect(status().isUnauthorized());
        call(first, post("/api/auth/logout", "{}")).andExpect(status().isNoContent());
        call(first, get("/api/auth/me")).andExpect(status().isUnauthorized());
        assertAudit("User", user, "auth.logout.others", "auth.logout");
    }

    @Test
    void auditRecordsCurrentDatabaseRoleAfterPromotion() throws Exception {
        String actor = staff(Role.SALES);
        long user = id(call(actor, get("/api/auth/me")).andExpect(status().isOk()), "$.user.id");
        call(owner, put("/api/staff/" + user + "/role", "{\"role\":\"MANAGER\"}")).andExpect(status().isOk());
        long category = id(call(actor, post("/api/categories", "{\"name\":\"Cat-" + UUID.randomUUID() + "\"}"))
                .andExpect(status().isCreated()), "$.id");
        List<AuditLog> entries = auditLogs.findAll().stream()
                .filter(a -> "Category".equals(a.getEntityType()) && Long.valueOf(category).equals(a.getEntityId())).toList();
        assertThat(entries).hasSize(1);
        assertThat(entries.getFirst().getActorId()).isEqualTo(user);
        assertThat(entries.getFirst().getActorRole()).isEqualTo("MANAGER");
    }

    @Test
    void approvedAdjustmentWithMaximumLengthReasonCanBeApplied() throws Exception {
        long product = product();
        long approval = id(call(warehouse, post("/api/stock/adjustments", adjustment(product, 16, "R".repeat(120))))
                .andExpect(status().isCreated()), "$.approval.id");
        call(manager, post("/api/approvals/" + approval + "/approve", "{}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("APPROVED"));
        assertStock(product, 16);
        assertReferencesFit(product);
    }

    @Test
    void purchasesWithMaximumLengthSuppliersCanBeReceivedDirectlyAndAfterApproval() throws Exception {
        long product = product();
        call(manager, post("/api/purchases", purchase(product, 1, "1", "S".repeat(120))))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("RECEIVED"));
        long purchase = id(call(warehouse, post("/api/purchases", purchase(product, 16, "0", "\uD83D\uDE00".repeat(60))))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("PENDING_APPROVAL")), "$.id");
        call(manager, post("/api/approvals/" + pendingPurchase(purchase) + "/approve", "{}"))
                .andExpect(status().isOk());
        assertStock(product, 17);
        assertReferencesFit(product);
    }

    private String staff(Role role) throws Exception {
        String email = unique("staff");
        userService.create(new CreateUserRequest("Test", role.label(), email, null, "Secret123!", role));
        return token(login(email, "Secret123!", clientIp()));
    }

    private static String clientIp() { return "2001:db8:" + UUID.randomUUID().toString().replace("-", "").substring(0, 24).replaceAll("(.{4})(?!$)", "$1:"); }

    private static String unique(String prefix) { return prefix + "-" + UUID.randomUUID() + "@test.local"; }

    private ResultActions login(String email, String password, String ip) throws Exception {
        return mvc.perform(post("/api/auth/login", "{\"email\":\"%s\",\"password\":\"%s\"}".formatted(email, password))
                .with(request -> { request.setRemoteAddr(ip); return request; }));
    }

    private String token(ResultActions result) throws Exception {
        return JsonPath.read(body(result.andExpect(status().isOk())), "$.token");
    }

    private long product() throws Exception {
        return id(call(owner, post("/api/products", productBody("Test Product", "SKU-" + UUID.randomUUID())))
                .andExpect(status().isCreated()), "$.id");
    }

    private static String productBody(String name, String sku) {
        return "{\"name\":\"%s\",\"sku\":\"%s\",\"price\":10,\"lowStockThreshold\":5}".formatted(name, sku);
    }

    private long customer() throws Exception {
        return id(call(sales, post("/api/customers", "{\"firstName\":\"Test\",\"lastName\":\"Customer\",\"email\":\"%s\"}"
                .formatted(unique("customer")))).andExpect(status().isCreated()), "$.id");
    }

    private long pendingPurchase(long target) throws Exception {
        List<Number> ids = JsonPath.read(body(call(owner, get("/api/approvals").param("status", "PENDING"))
                .andExpect(status().isOk())), "$[?(@.targetId == %d && @.type == 'PURCHASE')].id".formatted(target));
        assertThat(ids).hasSize(1);
        return ids.getFirst().longValue();
    }

    private static String purchase(long product, int quantity, String cost, String supplier) {
        return "{\"supplierName\":\"%s\",\"items\":[{\"productId\":%d,\"quantity\":%d,\"unitCost\":%s}]}"
                .formatted(supplier, product, quantity, cost);
    }

    private static String adjustment(long product, int quantity, String reason) {
        return "{\"productId\":%d,\"quantityChange\":%d,\"reason\":\"%s\"}".formatted(product, quantity, reason);
    }

    private static String addressBody() {
        return "{\"title\":\"Home\",\"addressLine\":\"123 Main Street\",\"city\":\"Istanbul\",\"country\":\"Turkey\"}";
    }

    private long seedAddress(long userId) {
        Address address = new Address();
        address.setUser(users.findById(userId).orElseThrow());
        address.setTitle("Home");
        address.setAddressLine("123 Main Street");
        address.setCity("Istanbul");
        address.setCountry("Turkey");
        return addresses.saveAndFlush(address).getId();
    }

    private void assertAddressUnavailable(long user, long address) throws Exception {
        String path = "/api/customers/" + user + "/addresses";
        call(sales, get(path)).andExpect(status().isNotFound());
        call(sales, post(path, addressBody())).andExpect(status().isNotFound());
        call(sales, put(path + "/" + address, addressBody())).andExpect(status().isNotFound());
        call(sales, delete(path + "/" + address)).andExpect(status().isNotFound());
        assertThat(addresses.findById(address).orElseThrow().isDeleted()).isFalse();
    }

    private void assertStock(long product, int quantity) throws Exception {
        call(owner, get("/api/products/" + product)).andExpect(status().isOk()).andExpect(jsonPath("$.stockQuantity").value(quantity));
    }

    private void assertReferencesFit(long product) throws Exception {
        List<String> references = JsonPath.read(body(call(owner, get("/api/stock/movements").param("productId", "" + product))
                .andExpect(status().isOk())), "$.content[*].reference");
        assertThat(references).isNotEmpty().allSatisfy(reference -> {
            assertThat(reference.length()).isLessThanOrEqualTo(120);
            assertThat(Character.isHighSurrogate(reference.charAt(reference.length() - 1))).isFalse();
        });
    }

    private void assertAudit(String type, long entity, String... actions) {
        List<AuditLog> entries = auditLogs.findAll().stream()
                .filter(a -> type.equals(a.getEntityType()) && Long.valueOf(entity).equals(a.getEntityId())).toList();
        for (String action : actions) {
            assertThat(entries.stream().filter(a -> action.equals(a.getAction())).toList()).hasSize(1)
                    .allSatisfy(a -> {
                        assertThat(a.getActorId()).isNotNull();
                        assertThat(a.getActorRole()).isNotBlank();
                    });
        }
    }

    private static MockMultipartFile image() {
        byte[] png = Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jRZkAAAAASUVORK5CYII=");
        return new MockMultipartFile("file", "../../image.html", "text/html", png);
    }

    private ResultActions call(String token, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header("Authorization", "Bearer " + token));
    }

    private ResultActions call(String token, org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header("Authorization", "Bearer " + token));
    }

    private static MockHttpServletRequestBuilder post(String url, String json) {
        return org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post(url).contentType(MediaType.APPLICATION_JSON).content(json);
    }

    private static MockHttpServletRequestBuilder put(String url, String json) {
        return org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(url).contentType(MediaType.APPLICATION_JSON).content(json);
    }

    private static long id(ResultActions result, String path) throws Exception { return ((Number) JsonPath.read(body(result), path)).longValue(); }
    private static String body(ResultActions result) throws Exception { return result.andReturn().getResponse().getContentAsString(); }
}
