package com.araskos.ecommerce;

import com.araskos.ecommerce.audit.AuditLogRepository;
import com.araskos.ecommerce.category.CategoryService;
import com.araskos.ecommerce.category.dto.CategoryRequest;
import com.araskos.ecommerce.dashboard.DashboardService;
import com.araskos.ecommerce.security.Actor;
import com.araskos.ecommerce.session.SessionMaintenance;
import com.araskos.ecommerce.throttle.CounterStore;
import com.araskos.ecommerce.user.Permission;
import com.araskos.ecommerce.user.Role;
import com.araskos.ecommerce.user.UserRepository;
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
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "app.demo-data.enabled=true",
        "spring.datasource.url=jdbc:h2:mem:authorization;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1"
})
class AuthorizationRegressionTests {
    @Autowired private WebApplicationContext context;
    @Autowired private UserService users;
    @Autowired private UserRepository userRepository;
    @Autowired private DashboardService dashboard;
    @Autowired private CategoryService categories;
    @Autowired private AuditLogRepository audit;
    @Autowired private SessionMaintenance maintenance;
    @Autowired private CounterStore counters;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private JwtEncoder jwtEncoder;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        SecurityContextHolder.clearContext();
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class)).build();
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void signedTokenWithMalformedSubjectReturnsUnauthorized() throws Exception {
        Instant now = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer("depotly-test")
                .subject("abc")
                .id(UUID.randomUUID().toString())
                .issuedAt(now)
                .expiresAt(now.plusSeconds(60))
                .build();
        String token = jwtEncoder.encode(JwtEncoderParameters.from(
                JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue();

        mvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void missingAndNonJwtAuthenticationCannotUseDashboardService() throws Exception {
        assertThat(Actor.isSystem()).isFalse();
        assertThat(Actor.can(Permission.DASHBOARD_VIEW)).isFalse();
        assertThat(Actor.id()).isNull();
        assertThat(Actor.name()).isEqualTo("Unknown");
        assertThatThrownBy(() -> dashboard.getSummary()).isInstanceOf(AccessDeniedException.class);
        mvc.perform(get("/api/dashboard")).andExpect(status().isUnauthorized());

        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "staff", "", List.of(new SimpleGrantedAuthority("DASHBOARD_VIEW"))));
        assertThat(Actor.isSystem()).isFalse();
        assertThat(Actor.can(Permission.DASHBOARD_VIEW)).isFalse();
        assertThat(Actor.id()).isNull();
        assertThat(Actor.name()).isEqualTo("Unknown");
        assertThatThrownBy(() -> dashboard.getSummary()).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void explicitSystemScopeRestoresItsCallerIncludingAfterFailure() {
        var previous = SecurityContextHolder.getContext();
        long products = Actor.runAsSystem(() -> {
            assertThat(Actor.isSystem()).isTrue();
            assertThat(Actor.id()).isNull();
            assertThat(Actor.name()).isEqualTo("System");
            Actor.runAsSystem(() -> assertThat(Actor.can(Permission.REPORTS_VIEW)).isTrue());
            return dashboard.getSummary().productCount();
        });
        assertThat(products).isPositive();
        assertThat(SecurityContextHolder.getContext()).isSameAs(previous);
        assertThatThrownBy(() -> Actor.runAsSystem((Runnable) () -> {
            throw new IllegalStateException("Stopped");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(SecurityContextHolder.getContext()).isSameAs(previous);
        assertThat(Actor.can(Permission.REPORTS_VIEW)).isFalse();
    }

    @Test
    void startupSeedingKeepsDeliveriesAndStaffApprovalIdentities() {
        assertThat(userRepository.findByEmailIgnoreCaseAndDeletedAtIsNull("admin@ecommerce.local")).isPresent();
        assertThat(jdbc.queryForObject("select count(*) from products", Long.class)).isPositive();
        assertThat(jdbc.queryForObject("select count(*) from buying where status = 'RECEIVED'", Long.class)).isPositive();
        assertThat(audit.findAll()).anySatisfy(a -> {
            assertThat(a.getAction()).isEqualTo("approval.approve");
            assertThat(a.getActorRole()).isEqualTo("MANAGER");
            assertThat(a.getActorId()).isNotNull();
        });
        assertThat(Actor.isSystem()).isFalse();
    }

    @Test
    void onlyExplicitSystemWorkWritesSystemAuditNames() {
        long unknown = categories.create(new CategoryRequest("Unknown-" + UUID.randomUUID(), null, null)).id();
        long system = Actor.runAsSystem(() -> categories.create(
                new CategoryRequest("System-" + UUID.randomUUID(), null, null)).id());
        assertThat(audit.findAll()).filteredOn(a -> "Category".equals(a.getEntityType()) && a.getEntityId().equals(unknown))
                .singleElement().satisfies(a -> assertThat(a.getActorName()).isEqualTo("Unknown"));
        assertThat(audit.findAll()).filteredOn(a -> "Category".equals(a.getEntityType()) && a.getEntityId().equals(system))
                .singleElement().satisfies(a -> {
                    assertThat(a.getActorName()).isEqualTo("System");
                    assertThat(a.getActorId()).isNull();
                });
    }

    @Test
    void nightlyMaintenanceRunsWithAnEmptyContextAndRestoresIt() {
        String key = "authorization:" + UUID.randomUUID();
        counters.take(key, 5, Duration.ofMinutes(15), Instant.now().minus(Duration.ofDays(2)));
        jdbc.execute("create table if not exists shedlock (name varchar(64) primary key, lock_until timestamp(3) not null,"
                + " locked_at timestamp(3) not null, locked_by varchar(255) not null)");
        jdbc.update("update shedlock set lock_until = ? where name = 'session-maintenance'",
                java.sql.Timestamp.valueOf(java.time.LocalDateTime.now().minusDays(1)));
        var previous = SecurityContextHolder.getContext();
        maintenance.cleanUp();
        assertThat(counters.get(key)).isNull();
        assertThat(SecurityContextHolder.getContext()).isSameAs(previous);
        assertThat(Actor.isSystem()).isFalse();
    }

    @Test
    void ownerMustUseCurrentPasswordToChangeTheirOwnPassword() throws Exception {
        String email = staff(Role.OWNER);
        String token = login(email, "Secret123!");
        long id = userRepository.findByEmailIgnoreCaseAndDeletedAtIsNull(email).orElseThrow().getId();
        String hash = userRepository.findById(id).orElseThrow().getPasswordHash();
        call(token, json("POST", "/api/staff/" + id + "/password-reset-link", "{}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("change my password")));
        assertThat(userRepository.findById(id).orElseThrow().getPasswordHash()).isEqualTo(hash);
        call(token, get("/api/auth/me")).andExpect(status().isOk());
        call(token, json("POST", "/api/auth/password", "{\"currentPassword\":\"Wrong123!\",\"newPassword\":\"Changed123!\"}"))
                .andExpect(status().isBadRequest());
        call(token, json("POST", "/api/auth/password", "{\"currentPassword\":\"Secret123!\",\"newPassword\":\"Changed123!\"}"))
                .andExpect(status().isNoContent());
        assertThat(login(email, "Changed123!")).isNotBlank();
    }

    @Test
    void ownerCanStillResetOtherStaffAndEndTheirSessions() throws Exception {
        String owner = login(staff(Role.OWNER), "Secret123!");
        String email = staff(Role.SALES);
        String oldSession = login(email, "Secret123!");
        long id = userRepository.findByEmailIgnoreCaseAndDeletedAtIsNull(email).orElseThrow().getId();
        String link = com.jayway.jsonpath.JsonPath.read(call(owner, json("POST", "/api/staff/" + id + "/password-reset-link", "{}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.token");
        // Creating the link changes nothing yet
        call(oldSession, get("/api/auth/me")).andExpect(status().isOk());
        mvc.perform(json("POST", "/api/auth/password-reset", "{\"token\":\"" + link + "\",\"password\":\"Changed123!\"}"))
                .andExpect(status().isNoContent());
        call(oldSession, get("/api/auth/me")).andExpect(status().isUnauthorized());
        assertThat(login(email, "Changed123!")).isNotBlank();
    }

    @Test
    void dashboardFieldsFollowEachStaffRolesPermissions() throws Exception {
        for (Role role : List.of(Role.OWNER, Role.MANAGER, Role.WAREHOUSE, Role.SALES)) {
            String token = login(staff(role), "Secret123!");
            Map<String, Object> data = JsonPath.read(body(call(token, get("/api/dashboard"))
                    .andExpect(status().isOk())), "$");
            boolean money = role.can(Permission.REPORTS_VIEW);
            boolean contacts = role.can(Permission.CUSTOMERS_VIEW);
            for (String field : List.of("revenueLast30Days", "revenuePrevious30Days", "inventoryValue", "salesLast14Days")) {
                assertVisibility(data.get(field), money);
            }
            assertThat((Number) data.get("productCount")).isNotNull();
            List<Map<String, Object>> orders = JsonPath.read(data, "$.recentOrders");
            assertThat(orders).isNotEmpty();
            for (Map<String, Object> order : orders) {
                assertVisibility(order.get("customerEmail"), contacts);
                assertVisibility(order.get("totalAmount"), money);
                if (!contacts) {
                    assertThat(order.get("shippingAddress")).isNull();
                    assertThat(order.get("note")).isNull();
                }
                List<Map<String, Object>> items = JsonPath.read(order, "$.items");
                assertThat(items).isNotEmpty();
                for (Map<String, Object> item : items) {
                    assertVisibility(item.get("unitPrice"), money);
                    assertVisibility(item.get("lineTotal"), money);
                }
            }
            List<Map<String, Object>> top = JsonPath.read(data, "$.topProducts");
            assertThat(top).isNotEmpty();
            top.forEach(p -> assertVisibility(p.get("revenue"), money));
            List<Map<String, Object>> stocks = JsonPath.read(data, "$.lowStockProducts");
            assertThat(stocks).isNotEmpty();
            for (Map<String, Object> stock : stocks) {
                assertVisibility(stock.get("unitPrice"), money);
                assertVisibility(stock.get("stockValue"), money);
            }
        }
    }

    @Test
    void customersCannotReachDashboard() throws Exception {
        String email = staff(Role.CUSTOMER);
        mvc.perform(json("POST", "/api/auth/login", "{\"email\":\"%s\",\"password\":\"Secret123!\"}".formatted(email)))
                .andExpect(status().isUnauthorized());
    }

    private static void assertVisibility(Object value, boolean visible) {
        if (visible) assertThat(value).isNotNull();
        else assertThat(value).isNull();
    }

    private String staff(Role role) {
        String email = "auth-" + UUID.randomUUID() + "@test.local";
        users.create(new CreateUserRequest("Test", role.label(), email, null, "Secret123!", role));
        return email;
    }

    private String login(String email, String password) throws Exception {
        return JsonPath.read(body(mvc.perform(json("POST", "/api/auth/login",
                "{\"email\":\"%s\",\"password\":\"%s\"}".formatted(email, password)))
                .andExpect(status().isOk())), "$.token");
    }

    private ResultActions call(String token, MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header("Authorization", "Bearer " + token));
    }

    private static MockHttpServletRequestBuilder json(String method, String path, String body) {
        return org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .request(org.springframework.http.HttpMethod.valueOf(method), path)
                .contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static String body(ResultActions result) throws Exception {
        return result.andReturn().getResponse().getContentAsString();
    }
}
