package com.araskos.ecommerce.auth.reset;

import com.araskos.ecommerce.audit.AuditLogRepository;
import com.araskos.ecommerce.security.OpaqueTokens;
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

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The owner hands a staff member a single-use link; the person sets the new password themselves. */
@SpringBootTest
class PasswordResetLinkTests {

    @Autowired private WebApplicationContext context;
    @Autowired private UserService userService;
    @Autowired private PasswordResetLinkRepository links;
    @Autowired private AuditLogRepository auditLogs;

    private MockMvc mvc;
    private String owner;

    @BeforeEach
    void setUp() throws Exception {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class)).build();
        owner = signIn(staff(Role.OWNER, "owner"), "Secret123!");
    }

    @Test
    void aLinkSetsANewPasswordOnceAndSignsThePersonOutEverywhere() throws Exception {
        String email = staff(Role.SALES, "sales");
        long id = id(email);
        String session = signIn(email, "Secret123!");
        String body = mvc.perform(post("/api/staff/" + id + "/password-reset-link").header("Authorization", "Bearer " + owner))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String token = JsonPath.read(body, "$.token");
        Instant expires = Instant.parse(JsonPath.read(body, "$.expiresAt"));
        assertThat(Duration.between(Instant.now(), expires)).isBetween(Duration.ofMinutes(59), Duration.ofMinutes(60));
        // Only the hash is stored
        assertThat(links.findById(token)).isEmpty();
        assertThat(links.findById(OpaqueTokens.hash(token))).isPresent();
        // Making the link changes nothing yet
        me(session).andExpect(status().isOk());

        call(post("/api/auth/password-reset/check"), "{\"token\":\"" + token + "\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.email").value(email)).andExpect(jsonPath("$.name").value("Reset Person"));
        // The password rules apply, and a refused password does not use up the link
        reset(token, "password123").andExpect(status().isBadRequest());
        reset(token, "Brand-New-Pass-7").andExpect(status().isNoContent());

        me(session).andExpect(status().isUnauthorized());
        signIn(email, "Brand-New-Pass-7");
        reset(token, "Another-Pass-8").andExpect(status().isConflict());
        call(post("/api/auth/password-reset/check"), "{\"token\":\"" + token + "\"}").andExpect(status().isConflict());
        assertThat(auditLogs.findAll()).anyMatch(a -> a.getAction().equals("staff.password-link") && Long.valueOf(id).equals(a.getEntityId()))
                .anyMatch(a -> a.getAction().equals("auth.password-reset") && Long.valueOf(id).equals(a.getEntityId()));
    }

    @Test
    void expiredReplacedAndForeignLinksAreRefused() throws Exception {
        long id = id(staff(Role.WAREHOUSE, "warehouse"));
        String first = link(id);
        String second = link(id);
        reset(first, "Brand-New-Pass-7").andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(PasswordResetService.INVALID));

        PasswordResetLink row = links.findById(OpaqueTokens.hash(second)).orElseThrow();
        row.setExpiresAt(LocalDateTime.now().minusMinutes(1));
        links.save(row);
        reset(second, "Brand-New-Pass-7").andExpect(status().isConflict());

        reset("A".repeat(43), "Brand-New-Pass-7").andExpect(status().isConflict());
        reset("short", "Brand-New-Pass-7").andExpect(status().isConflict());

        // A link of an account that was deactivated in the meantime
        String third = link(id);
        mvc.perform(delete("/api/staff/" + id).header("Authorization", "Bearer " + owner)).andExpect(status().isNoContent());
        reset(third, "Brand-New-Pass-7").andExpect(status().isConflict());
    }

    @Test
    void onlyTheOwnerMakesLinksAndNotForThemselves() throws Exception {
        String managerEmail = staff(Role.MANAGER, "manager");
        String manager = signIn(managerEmail, "Secret123!");
        long sales = id(staff(Role.SALES, "sales"));
        mvc.perform(post("/api/staff/" + sales + "/password-reset-link").header("Authorization", "Bearer " + manager))
                .andExpect(status().isForbidden());
        long self = JsonPath.<Integer>read(me(owner).andReturn().getResponse().getContentAsString(), "$.user.id");
        mvc.perform(post("/api/staff/" + self + "/password-reset-link").header("Authorization", "Bearer " + owner))
                .andExpect(status().isConflict());
        // The old direct password setting is gone: the owner never learns a staff member's password
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/staff/" + sales + "/password")
                        .header("Authorization", "Bearer " + owner).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"password\":\"Changed123!\"}"))
                .andExpect(result -> assertThat(result.getResponse().getStatus()).isIn(404, 405));
    }

    private String link(long id) throws Exception {
        return JsonPath.read(mvc.perform(post("/api/staff/" + id + "/password-reset-link").header("Authorization", "Bearer " + owner))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.token");
    }

    private ResultActions reset(String token, String password) throws Exception {
        return call(post("/api/auth/password-reset"), "{\"token\":\"%s\",\"password\":\"%s\"}".formatted(token, password));
    }

    private ResultActions call(MockHttpServletRequestBuilder request, String body) throws Exception {
        return mvc.perform(request.contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions me(String token) throws Exception {
        return mvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + token));
    }

    private String staff(Role role, String prefix) {
        String email = prefix + "-" + UUID.randomUUID() + "@shop.test";
        userService.create(new CreateUserRequest("Reset", "Person", email, null, "Secret123!", role));
        return email;
    }

    private long id(String email) throws Exception {
        return JsonPath.<Integer>read(me(signIn(email, "Secret123!")).andReturn().getResponse().getContentAsString(), "$.user.id");
    }

    private String signIn(String email, String password) throws Exception {
        return JsonPath.read(call(post("/api/auth/login"), "{\"email\":\"%s\",\"password\":\"%s\"}".formatted(email, password))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.token");
    }
}
