package com.araskos.ecommerce;

import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * End-to-end tests through the real HTTP layer, security filters, services and an in-memory database.
 */
@SpringBootTest
class ApiIntegrationTests {

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private com.araskos.ecommerce.user.UserService userService;

    private MockMvc mvc;
    private String adminToken;

    @BeforeEach
    void setUp() throws Exception {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
        String adminEmail = "admin-" + UUID.randomUUID() + "@test.local";
        userService.create(new com.araskos.ecommerce.user.dto.CreateUserRequest(
                "Test", "Admin", adminEmail, null, "Admin123!", com.araskos.ecommerce.user.Role.ADMIN));
        adminToken = login(adminEmail, "Admin123!");
    }

    @Test
    void protectedEndpointsRequireTheRightRole() throws Exception {
        mvc.perform(get("/api/products")).andExpect(status().isUnauthorized());

        String customerToken = register("shopper-" + UUID.randomUUID() + "@test.local");
        mvc.perform(get("/api/products").header("Authorization", "Bearer " + customerToken))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/products").header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk());

        // The public catalogue works without signing in
        mvc.perform(get("/api/shop/products")).andExpect(status().isOk());
    }

    @Test
    void wrongPasswordIsRejected() throws Exception {
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"nobody@test.local\",\"password\":\"wrong-password\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.detail").value("Invalid email or password"));
    }

    @Test
    void purchaseCheckoutAndCancellationKeepStockCorrect() throws Exception {
        // Admin sets up a product and receives 5 units from a supplier
        String category = body(asAdmin(post("/api/categories"), "{\"name\":\"Cat-" + UUID.randomUUID() + "\"}")
                .andExpect(status().isCreated()));
        long categoryId = ((Number) JsonPath.read(category, "$.id")).longValue();
        String sku = "TST-" + UUID.randomUUID().toString().substring(0, 8);
        String product = body(asAdmin(post("/api/products"), """
                {"name":"Test Kettle","sku":"%s","categoryId":%d,"price":49.90,"lowStockThreshold":1}
                """.formatted(sku, categoryId)).andExpect(status().isCreated()));
        long productId = ((Number) JsonPath.read(product, "$.id")).longValue();
        asAdmin(post("/api/purchases"), """
                {"supplierName":"Kettle Supply","items":[{"productId":%d,"quantity":5,"unitCost":20.00}]}
                """.formatted(productId)).andExpect(status().isCreated());
        assertStock(productId, 5);

        // A customer signs up, saves an address and buys 3
        String token = register("buyer-" + UUID.randomUUID() + "@test.local");
        String address = body(mvc.perform(post("/api/shop/me/addresses").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"Home\",\"addressLine\":\"Main St 1\",\"city\":\"Poznan\",\"country\":\"Poland\"}"))
                .andExpect(status().isCreated()));
        long addressId = ((Number) JsonPath.read(address, "$.id")).longValue();
        String order = body(mvc.perform(post("/api/shop/me/orders").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"addressId\":%d,\"items\":[{\"productId\":%d,\"quantity\":3}]}".formatted(addressId, productId)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.totalAmount").value(149.70)));
        long orderId = ((Number) JsonPath.read(order, "$.id")).longValue();
        assertStock(productId, 2);

        // Asking for more than is left is rejected and changes nothing
        mvc.perform(post("/api/shop/me/orders").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"addressId\":%d,\"items\":[{\"productId\":%d,\"quantity\":3}]}".formatted(addressId, productId)))
                .andExpect(status().isConflict());
        assertStock(productId, 2);

        // Cancelling the order puts the 3 units back
        mvc.perform(post("/api/shop/me/orders/" + orderId + "/cancel").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));
        assertStock(productId, 5);

        // Another customer cannot see this order
        String stranger = register("stranger-" + UUID.randomUUID() + "@test.local");
        mvc.perform(get("/api/shop/me/orders/" + orderId).header("Authorization", "Bearer " + stranger))
                .andExpect(status().isNotFound());
    }

    @Test
    void invalidInputReturnsFieldErrors() throws Exception {
        asAdmin(post("/api/products"), "{\"name\":\"\",\"sku\":\"bad sku!\",\"price\":-1}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.name").exists())
                .andExpect(jsonPath("$.errors.sku").exists())
                .andExpect(jsonPath("$.errors.price").exists());
    }

    private void assertStock(long productId, int expected) throws Exception {
        String product = body(mvc.perform(get("/api/products/" + productId).header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk()));
        assertThat((Integer) JsonPath.read(product, "$.stockQuantity")).isEqualTo(expected);
    }

    private ResultActions asAdmin(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request,
                                  String json) throws Exception {
        return mvc.perform(request.header("Authorization", "Bearer " + adminToken)
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private String register(String email) throws Exception {
        String response = body(mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"firstName\":\"Test\",\"lastName\":\"Buyer\",\"email\":\"%s\",\"password\":\"Buyer123!\"}".formatted(email)))
                .andExpect(status().isCreated()));
        return JsonPath.read(response, "$.token");
    }

    private String login(String email, String password) throws Exception {
        String response = body(mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"%s\",\"password\":\"%s\"}".formatted(email, password)))
                .andExpect(status().isOk()));
        return JsonPath.read(response, "$.token");
    }

    private static String body(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString();
    }
}
