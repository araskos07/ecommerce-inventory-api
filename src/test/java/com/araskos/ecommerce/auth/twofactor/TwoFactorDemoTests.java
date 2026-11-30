package com.araskos.ecommerce.auth.twofactor;

import com.araskos.ecommerce.user.Role;
import com.araskos.ecommerce.user.UserRepository;
import com.araskos.ecommerce.user.UserService;
import com.araskos.ecommerce.user.dto.CreateUserRequest;
import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.Filter;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * In the public demo every visitor shares the published owner account. Forcing an authenticator on it would let
 * the first visitor lock everybody else out, so the demo accounts sign in with their password and cannot set one up.
 */
@SpringBootTest(properties = {"app.two-factor.owner-required=true", "app.demo-mode=true"})
class TwoFactorDemoTests {

    @Autowired private WebApplicationContext context;
    @Autowired private UserService userService;
    @Autowired private UserRepository users;

    @Test
    void theDemoOwnerIsNotForcedAndCannotEnrolWhileOtherOwnersAre() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class)).build();
        if (users.findByEmailIgnoreCaseAndDeletedAtIsNull("admin@ecommerce.local").isEmpty()) {
            userService.create(new CreateUserRequest("Demo", "Owner", "admin@ecommerce.local", null, "Admin123!", Role.OWNER));
        }
        String token = JsonPath.read(login(mvc, "admin@ecommerce.local", "Admin123!").andExpect(status().isOk())
                .andExpect(jsonPath("$.twoFactor").doesNotExist()).andReturn().getResponse().getContentAsString(), "$.token");
        mvc.perform(post("/api/auth/two-factor/setup").header("Authorization", "Bearer " + token))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.startsWith("This is a public demo")));

        String other = "owner-" + UUID.randomUUID() + "@shop.test";
        userService.create(new CreateUserRequest("Real", "Owner", other, null, "Secret123!", Role.OWNER));
        login(mvc, other, "Secret123!").andExpect(jsonPath("$.twoFactor").value("ENROL"));
    }

    private static ResultActions login(MockMvc mvc, String email, String password) throws Exception {
        return mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"%s\",\"password\":\"%s\"}".formatted(email, password)));
    }
}
