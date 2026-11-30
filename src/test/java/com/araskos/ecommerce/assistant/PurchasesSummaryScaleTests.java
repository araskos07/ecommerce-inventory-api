package com.araskos.ecommerce.assistant;

import com.araskos.ecommerce.assistant.tool.AssistantTool;
import com.araskos.ecommerce.assistant.tool.Caller;
import com.araskos.ecommerce.assistant.tool.ToolArgs;
import com.araskos.ecommerce.user.Role;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/** The purchases summary counts every purchase of the period, however many there are. */
@SpringBootTest(properties = {
        "app.demo-data.enabled=false",
        "spring.datasource.url=jdbc:h2:mem:purchasesummary;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1"
})
class PurchasesSummaryScaleTests {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired private List<AssistantTool> tools;
    @Autowired private JdbcTemplate jdbc;

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void moreThanTenThousandPurchasesAreAllCounted() {
        LocalDate today = LocalDate.now();
        LocalDateTime now = LocalDateTime.now();
        List<Object[]> rows = new ArrayList<>();
        for (int i = 0; i < 10_050; i++) {
            String supplier = i < 10_000 ? "Bulk Supply" : "Small Supply";
            String status = i % 50 == 0 ? "REJECTED" : "RECEIVED";
            rows.add(new Object[]{supplier, today.minusDays(i % 30), new java.math.BigDecimal("1.25"), status, now, now});
        }
        jdbc.batchUpdate("insert into buying (supplier_name, purchase_date, total_amount, status, created_datetime, updated_datetime)"
                + " values (?, ?, ?, ?, ?, ?)", rows);

        Set<String> owner = Role.OWNER.permissions().stream().map(Enum::name).collect(Collectors.toSet());
        Jwt jwt = Jwt.withTokenValue("test").header("alg", "none").subject("1").claim("name", "Owner").build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt,
                owner.stream().map(SimpleGrantedAuthority::new).toList()));
        AssistantTool tool = tools.stream().filter(t -> t.name().equals("purchases_summary")).findFirst().orElseThrow();
        JsonNode result = JSON.valueToTree(tool.run(new ToolArgs(JSON.readTree("{\"days\":90}")), new Caller(1, owner)));

        assertThat(result.path("purchases").asLong()).isEqualTo(10_050);
        assertThat(result.path("byStatus").path("REJECTED").path("count").asLong()).isEqualTo(201);
        assertThat(result.path("byStatus").path("RECEIVED").path("count").asLong()).isEqualTo(9_849);
        assertThat(result.path("byStatus").path("RECEIVED").path("amount").decimalValue()).isEqualByComparingTo("12311.25");
        assertThat(result.path("topSuppliers").get(0).path("supplier").asString()).isEqualTo("Bulk Supply");
        assertThat(result.path("topSuppliers").get(0).path("purchases").asLong()).isEqualTo(9_800);
        assertThat(result.path("topSuppliers").get(1).path("purchases").asLong()).isEqualTo(49);
        assertThat(result.path("latest")).hasSize(10);
    }
}
