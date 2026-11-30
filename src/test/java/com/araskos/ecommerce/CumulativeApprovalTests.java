package com.araskos.ecommerce;

import com.araskos.ecommerce.approval.ApprovalDecisionService;
import com.araskos.ecommerce.approval.ApprovalWindow;
import com.araskos.ecommerce.common.BusinessException;
import com.araskos.ecommerce.product.ProductService;
import com.araskos.ecommerce.product.dto.ProductRequest;
import com.araskos.ecommerce.purchase.PurchaseService;
import com.araskos.ecommerce.purchase.dto.PurchaseRequest;
import com.araskos.ecommerce.purchase.dto.PurchaseResponse;
import com.araskos.ecommerce.security.Actor;
import com.araskos.ecommerce.settings.ApprovalRules;
import com.araskos.ecommerce.settings.SettingsService;
import com.araskos.ecommerce.stock.StockService;
import com.araskos.ecommerce.stock.dto.StockAdjustmentRequest;
import com.araskos.ecommerce.user.Role;
import com.araskos.ecommerce.user.UserService;
import com.araskos.ecommerce.user.dto.CreateUserRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The approval limits applied to one person's 24-hour totals (ADR 0009): splitting a large correction or
 * delivery into small ones still ends in an approval request. Limits here: €2500 and 15 units.
 */
@SpringBootTest
class CumulativeApprovalTests {

    @Autowired
    private StockService stockService;

    @Autowired
    private PurchaseService purchaseService;

    @Autowired
    private ProductService productService;

    @Autowired
    private UserService userService;

    @Autowired
    private ApprovalDecisionService decisions;

    @Autowired
    private SettingsService settingsService;

    @Autowired
    private JdbcTemplate jdbc;

    private ApprovalRules original;

    @BeforeEach
    void setRules() {
        original = settingsService.approvalRules();
        rules(true);
    }

    @AfterEach
    void restoreRules() {
        SecurityContextHolder.clearContext();
        Actor.runAsSystem(() -> settingsService.update(new SettingsService.RulesRequest(original.purchaseThreshold(),
                original.stockAdjustmentThreshold(), original.orderCancelNeedsApproval(), original.cumulativeThresholds())));
    }

    @Test
    void smallRemovalsOfOneProductWithin24HoursGoToApprovalOnceTheTotalIsOverTheLimit() {
        long product = productWithStock(100);
        Long warehouse = staff(Role.WAREHOUSE);
        Long manager = staff(Role.MANAGER);

        var first = as(warehouse, Role.WAREHOUSE, () -> adjust(product, -15));
        var second = as(warehouse, Role.WAREHOUSE, () -> adjust(product, -15));

        assertThat(first.movement()).isNotNull();
        assertThat(second.movement()).isNull();
        assertThat(second.approval().summary()).endsWith("by -15 (24-hour total: 30 units)");
        assertThat(stockOf(product)).isEqualTo(85);

        // Approved: applied, and still part of the requester's total
        as(manager, Role.MANAGER, () -> decisions.approve(second.approval().id(), null));
        assertThat(stockOf(product)).isEqualTo(70);
        assertThat(jdbc.queryForObject("select created_by from stock_movements where product_id = ? order by id desc limit 1",
                Long.class, product)).isEqualTo(warehouse);
        var third = as(warehouse, Role.WAREHOUSE, () -> adjust(product, -15));
        assertThat(third.approval().summary()).endsWith("(24-hour total: 45 units)");

        // Rejected: not counted any more
        as(manager, Role.MANAGER, () -> decisions.reject(third.approval().id(), null));
        var fourth = as(warehouse, Role.WAREHOUSE, () -> adjust(product, -15));
        assertThat(fourth.approval().summary()).endsWith("(24-hour total: 45 units)");
        assertThat(stockOf(product)).isEqualTo(70);
    }

    @Test
    void additionsAndRemovalsAreAddedUpAsUnitsAndAWaitingRequestBlocksTheNextOne() {
        long product = productWithStock(100);
        Long warehouse = staff(Role.WAREHOUSE);

        assertThat(as(warehouse, Role.WAREHOUSE, () -> adjust(product, 10)).movement()).isNotNull();
        var removal = as(warehouse, Role.WAREHOUSE, () -> adjust(product, -10));

        assertThat(removal.approval().summary()).endsWith("(24-hour total: 20 units)");
        // The waiting request counts too, so the next small one cannot slip past it
        assertThatThrownBy(() -> as(warehouse, Role.WAREHOUSE, () -> adjust(product, -1)))
                .isInstanceOf(BusinessException.class).hasMessage("There is already a pending request for this");
        assertThat(stockOf(product)).isEqualTo(110);
    }

    @Test
    void adjustmentsMoreThan24HoursApartAreNotAddedUp() {
        long product = productWithStock(100);
        Long warehouse = staff(Role.WAREHOUSE);

        as(warehouse, Role.WAREHOUSE, () -> adjust(product, -15));
        jdbc.update("update stock_movements set created_datetime = ? where product_id = ? and created_by = ?",
                LocalDateTime.now().minusHours(25), product, warehouse);
        var later = as(warehouse, Role.WAREHOUSE, () -> adjust(product, -15));

        assertThat(later.movement()).isNotNull();
        assertThat(stockOf(product)).isEqualTo(70);
    }

    @Test
    void otherPeopleAndOtherProductsAreNotAddedUp() {
        long product = productWithStock(100);
        long other = productWithStock(100);
        Long first = staff(Role.WAREHOUSE);
        Long second = staff(Role.WAREHOUSE);

        assertThat(as(first, Role.WAREHOUSE, () -> adjust(product, -15)).movement()).isNotNull();
        assertThat(as(second, Role.WAREHOUSE, () -> adjust(product, -15)).movement()).isNotNull();
        assertThat(as(first, Role.WAREHOUSE, () -> adjust(other, -15)).movement()).isNotNull();
    }

    @Test
    void aSingleLargeAdjustmentKeepsItsPlainSummary() {
        long product = productWithStock(100);
        Long warehouse = staff(Role.WAREHOUSE);

        var large = as(warehouse, Role.WAREHOUSE, () -> adjust(product, -20));

        assertThat(large.approval().summary()).doesNotContain("24-hour").endsWith("by -20");
    }

    @Test
    void managersAndOwnersAreNotLimitedByTheirTotals() {
        long product = productWithStock(100);
        Long manager = staff(Role.MANAGER);
        Long owner = staff(Role.OWNER);

        for (int i = 0; i < 3; i++) {
            assertThat(as(manager, Role.MANAGER, () -> adjust(product, -15)).movement()).isNotNull();
            assertThat(as(owner, Role.OWNER, () -> adjust(product, -15)).movement()).isNotNull();
        }
        assertThat(as(manager, Role.MANAGER, () -> purchase("Acme", product, 10, "200.00")).status().name()).isEqualTo("RECEIVED");
        assertThat(as(manager, Role.MANAGER, () -> purchase("Acme", product, 10, "200.00")).status().name()).isEqualTo("RECEIVED");
        assertThat(stockOf(product)).isEqualTo(30);
    }

    @Test
    void withTheRuleOffOnlySingleActionsAreChecked() {
        rules(false);
        long product = productWithStock(100);
        Long warehouse = staff(Role.WAREHOUSE);

        for (int i = 0; i < 4; i++) {
            assertThat(as(warehouse, Role.WAREHOUSE, () -> adjust(product, -15)).movement()).isNotNull();
        }
        assertThat(as(warehouse, Role.WAREHOUSE, () -> purchase("Acme", product, 10, "200.00")).status().name()).isEqualTo("RECEIVED");
        assertThat(as(warehouse, Role.WAREHOUSE, () -> purchase("Acme", product, 10, "200.00")).status().name()).isEqualTo("RECEIVED");
        assertThat(stockOf(product)).isEqualTo(60);
    }

    @Test
    void purchasesFromOneSupplierSplitAcrossInvoicesAreAddedUp() {
        long a = productWithStock(0);
        long b = productWithStock(0);
        Long warehouse = staff(Role.WAREHOUSE);
        String supplier = "Acme Trading " + UUID.randomUUID().toString().substring(0, 6);

        var first = as(warehouse, Role.WAREHOUSE, () -> purchase(supplier, a, 10, "150.00"));
        // The same supplier written differently: case and spaces do not matter
        var second = as(warehouse, Role.WAREHOUSE, () -> purchase("  " + supplier.toUpperCase(java.util.Locale.ROOT).replace(" ", "   "), b, 10, "150.00"));

        assertThat(first.status().name()).isEqualTo("RECEIVED");
        assertThat(second.status().name()).isEqualTo("PENDING_APPROVAL");
        assertThat(pendingSummary(second.id())).endsWith("(24-hour total from this supplier: €3000.00, 10 units of one product)");
        assertThat(stockOf(b)).isZero();
    }

    @Test
    void unitsOfOneProductFromOneSupplierAreAddedUpAcrossInvoices() {
        long product = productWithStock(0);
        Long warehouse = staff(Role.WAREHOUSE);
        String supplier = "Units Ltd " + UUID.randomUUID().toString().substring(0, 6);

        assertThat(as(warehouse, Role.WAREHOUSE, () -> purchase(supplier, product, 10, "1.00")).status().name()).isEqualTo("RECEIVED");
        var second = as(warehouse, Role.WAREHOUSE, () -> purchase(supplier, product, 10, "1.00"));

        assertThat(second.status().name()).isEqualTo("PENDING_APPROVAL");
        assertThat(pendingSummary(second.id())).endsWith("(24-hour total from this supplier: €20.00, 20 units of one product)");
    }

    @Test
    void aWaitingPurchaseCountsTowardTheTotalAndARejectedOneDoesNot() {
        long product = productWithStock(0);
        Long warehouse = staff(Role.WAREHOUSE);
        Long manager = staff(Role.MANAGER);
        String supplier = "Waiting GmbH " + UUID.randomUUID().toString().substring(0, 6);

        var large = as(warehouse, Role.WAREHOUSE, () -> purchase(supplier, product, 1, "3000.00"));
        var small = as(warehouse, Role.WAREHOUSE, () -> purchase(supplier, product, 1, "100.00"));
        assertThat(large.status().name()).isEqualTo("PENDING_APPROVAL");
        assertThat(small.status().name()).isEqualTo("PENDING_APPROVAL");
        assertThat(pendingSummary(small.id())).contains("€3100.00");

        as(manager, Role.MANAGER, () -> decisions.reject(approvalOf(large.id()), null));
        as(manager, Role.MANAGER, () -> decisions.reject(approvalOf(small.id()), null));
        assertThat(as(warehouse, Role.WAREHOUSE, () -> purchase(supplier, product, 1, "100.00")).status().name()).isEqualTo("RECEIVED");
    }

    @Test
    void punctuationFullWidthAndLookAlikeSpellingsAreOneSupplier() {
        long product = productWithStock(0);
        Long warehouse = staff(Role.WAREHOUSE);
        String tag = UUID.randomUUID().toString().substring(0, 6);

        assertThat(as(warehouse, Role.WAREHOUSE, () -> purchase("Acme Ltd " + tag, product, 1, "1000.00")).status().name()).isEqualTo("RECEIVED");
        assertThat(as(warehouse, Role.WAREHOUSE, () -> purchase("Acme Ltd. " + tag, product, 1, "1000.00")).status().name()).isEqualTo("RECEIVED");
        // Full-width A and a Cyrillic "с" and "е"
        assertThat(as(warehouse, Role.WAREHOUSE, () -> purchase("Ａсmе Ltd " + tag, product, 1, "1000.00")).status().name())
                .isEqualTo("PENDING_APPROVAL");
    }

    @Test
    void greekNamesDifferingOnlyInCaseAreOneSupplier() {
        long product = productWithStock(0);
        Long warehouse = staff(Role.WAREHOUSE);
        String tag = UUID.randomUUID().toString().substring(0, 6);

        assertThat(as(warehouse, Role.WAREHOUSE, () -> purchase(tag + " ΟΣ", product, 1, "2000.00")).status().name()).isEqualTo("RECEIVED");
        assertThat(as(warehouse, Role.WAREHOUSE, () -> purchase(tag + " οσ", product, 1, "2000.00")).status().name())
                .isEqualTo("PENDING_APPROVAL");
    }

    @Test
    void aSupplierNameThatExpandsWhenNormalisedCanStillBeBooked() {
        long product = productWithStock(0);
        Long warehouse = staff(Role.WAREHOUSE);
        // 120 characters that NFKC turns into well over a thousand
        String supplier = "ﷺ".repeat(120);

        assertThat(as(warehouse, Role.WAREHOUSE, () -> purchase(supplier, product, 1, "10.00")).status().name()).isEqualTo("RECEIVED");
        rules(false);
        assertThat(as(warehouse, Role.WAREHOUSE, () -> purchase(supplier, product, 1, "10.00")).status().name()).isEqualTo("RECEIVED");
        assertThat(ApprovalWindow.supplierKey(supplier)).hasSize(64);
        assertThat(ApprovalWindow.supplierKey("...")).isNotEqualTo(ApprovalWindow.supplierKey("!!!")).hasSize(64);
    }

    @Test
    void purchasesFromDifferentSuppliersAreNotAddedUp() {
        long product = productWithStock(0);
        Long warehouse = staff(Role.WAREHOUSE);
        String tag = UUID.randomUUID().toString().substring(0, 6);

        assertThat(as(warehouse, Role.WAREHOUSE, () -> purchase("Alpha " + tag, product, 10, "200.00")).status().name()).isEqualTo("RECEIVED");
        assertThat(as(warehouse, Role.WAREHOUSE, () -> purchase("Beta " + tag, product, 10, "200.00")).status().name()).isEqualTo("RECEIVED");
        assertThat(stockOf(product)).isEqualTo(20);
    }

    @Test
    void purchasesMoreThan24HoursApartAreNotAddedUp() {
        long product = productWithStock(0);
        Long warehouse = staff(Role.WAREHOUSE);
        String supplier = "Old Supplier " + UUID.randomUUID().toString().substring(0, 6);

        var first = as(warehouse, Role.WAREHOUSE, () -> purchase(supplier, product, 10, "200.00"));
        jdbc.update("update buying set created_datetime = ? where id = ?", LocalDateTime.now().minusHours(25), first.id());

        assertThat(as(warehouse, Role.WAREHOUSE, () -> purchase(supplier, product, 10, "200.00")).status().name()).isEqualTo("RECEIVED");
    }

    @Test
    void supplierNamesAreGroupedWithoutCaseOrWhitespace() {
        assertThat(ApprovalWindow.supplierKey(" Nordic Home  &	Tech ")).isEqualTo(ApprovalWindow.supplierKey("nordic home tech"));
        assertThat(ApprovalWindow.supplierKey("İSTANBUL")).isEqualTo(ApprovalWindow.supplierKey("İSTANBUL".toUpperCase(java.util.Locale.ROOT)));
    }

    private void rules(boolean cumulative) {
        Actor.runAsSystem(() -> settingsService.update(new SettingsService.RulesRequest(new BigDecimal("2500.00"), 15, true, cumulative)));
    }

    private StockService.AdjustmentResult adjust(long product, int change) {
        return stockService.adjust(new StockAdjustmentRequest(product, change, "Recount"));
    }

    private PurchaseResponse purchase(String supplier, long product, int quantity, String unitCost) {
        return purchaseService.create(new PurchaseRequest(supplier, null, null, null,
                List.of(new PurchaseRequest.Item(product, quantity, new BigDecimal(unitCost)))));
    }

    private String pendingSummary(Long purchaseId) {
        return jdbc.queryForObject("select summary from approval_requests where type = 'PURCHASE' and target_id = ?", String.class, purchaseId);
    }

    private Long approvalOf(Long purchaseId) {
        return jdbc.queryForObject("select id from approval_requests where type = 'PURCHASE' and target_id = ?", Long.class, purchaseId);
    }

    private long productWithStock(int quantity) {
        String sku = "CA-" + UUID.randomUUID().toString().substring(0, 8);
        long id = productService.create(new ProductRequest("Item " + sku, sku, null, null, new BigDecimal("10.00"), null)).id();
        if (quantity > 0) {
            stockService.applyAdjustment(id, quantity, "Opening stock");
        }
        return id;
    }

    private int stockOf(long productId) {
        return jdbc.queryForObject("select quantity from stocks where product_id = ?", Integer.class, productId);
    }

    private Long staff(Role role) {
        String email = "cumulative-" + UUID.randomUUID().toString().substring(0, 8) + "@test.local";
        return userService.create(new CreateUserRequest("Test", role.name(), email, null, "Secret123x", role)).id();
    }

    /** Runs the work signed in as this staff member, the way a request would. */
    private static <T> T as(Long userId, Role role, Supplier<T> work) {
        Jwt jwt = Jwt.withTokenValue("test").header("alg", "none").subject(String.valueOf(userId)).claim("name", "Test " + role.name()).build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt,
                role.permissions().stream().map(p -> new SimpleGrantedAuthority(p.name())).toList()));
        try {
            return work.get();
        } finally {
            SecurityContextHolder.clearContext();
        }
    }
}
