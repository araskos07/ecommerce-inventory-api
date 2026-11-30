package com.araskos.ecommerce.assistant.tool;

import com.araskos.ecommerce.purchase.PurchaseController;
import com.araskos.ecommerce.purchase.PurchaseService;
import com.araskos.ecommerce.purchase.PurchaseStatus;
import com.araskos.ecommerce.user.Permission;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Goods received from suppliers over the last days: totals per status, top suppliers, latest purchases. */
@Component
public class PurchasesSummaryTool implements AssistantTool {

    static final int MAX_ROWS = 10;


    private final PurchaseController purchases;

    public PurchasesSummaryTool(PurchaseController purchases) {
        this.purchases = purchases;
    }

    @Override
    public String name() {
        return "purchases_summary";
    }

    @Override
    public String description() {
        return "Summary of purchases (goods bought from suppliers) dated within the last N days (default 90,"
                + " at most 366): count and amount per status (RECEIVED, PENDING_APPROVAL, REJECTED), the top"
                + " suppliers by amount and the " + MAX_ROWS + " latest purchases.";
    }

    @Override
    public String schema() {
        return """
                {"type":"object","properties":{"days":{"type":"integer","minimum":1,"maximum":366}},\
                "additionalProperties":false}""";
    }

    @Override
    public Permission permission() {
        return Permission.PURCHASES_VIEW;
    }

    @Override
    public Object run(ToolArgs args, Caller caller) {
        int days = args.only("days").integer("days", 1, 366, 90);
        LocalDate to = LocalDate.now();
        LocalDate from = to.minusDays(days - 1L);
        // Every purchase in the period is counted and summed by the database; only the latest rows are loaded
        PurchaseService.Summary summary = purchases.summary(from, 5);
        Map<String, Total> byStatus = new LinkedHashMap<>();
        summary.byStatus().forEach((status, total) -> byStatus.put(status.name(), new Total(total.count(), total.amount())));
        List<Supplier> suppliers = summary.topSuppliers().stream()
                .map(t -> new Supplier(Objects.requireNonNullElse(Clip.text(t.supplier(), 80), ""), t.purchases(), t.amount()))
                .toList();
        List<Row> latest = purchases.search(null, from, null, null, 0, MAX_ROWS).content().stream()
                .map(p -> new Row(Clip.text(p.supplierName(), 80), Clip.text(p.invoiceNumber(), 40), p.purchaseDate(),
                        p.totalAmount(), p.status(), p.itemCount()))
                .toList();
        return new Result(from, to, summary.purchases(), byStatus, suppliers, latest);
    }

    record Total(long count, BigDecimal amount) {
    }

    record Supplier(String supplier, long purchases, BigDecimal amount) {
    }

    record Row(String supplier, String invoiceNumber, LocalDate date, BigDecimal total, PurchaseStatus status,
               int units) {
    }

    record Result(LocalDate from, LocalDate to, long purchases, Map<String, Total> byStatus,
                  List<Supplier> topSuppliers, List<Row> latest) {
    }
}
