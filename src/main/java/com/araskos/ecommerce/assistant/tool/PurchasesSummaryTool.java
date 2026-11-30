package com.araskos.ecommerce.assistant.tool;

import com.araskos.ecommerce.common.Paging;
import com.araskos.ecommerce.purchase.PurchaseController;
import com.araskos.ecommerce.purchase.PurchaseStatus;
import com.araskos.ecommerce.purchase.dto.PurchaseResponse;
import com.araskos.ecommerce.user.Permission;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/** Goods received from suppliers over the last days: totals per status, top suppliers, latest purchases. */
@Component
public class PurchasesSummaryTool implements AssistantTool {

    static final int MAX_ROWS = 10;

    // At most this many pages of purchases are read for one summary
    private static final int MAX_PAGES = 20;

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
        List<PurchaseResponse> inRange = new ArrayList<>();
        for (int page = 0; page < MAX_PAGES; page++) {
            var batch = purchases.search(null, from, null, null, page, Paging.MAX_SIZE);
            inRange.addAll(batch.content());
            if (page + 1 >= batch.totalPages()) {
                break;
            }
        }
        Map<String, Total> byStatus = new LinkedHashMap<>();
        for (PurchaseStatus s : PurchaseStatus.values()) {
            List<PurchaseResponse> of = inRange.stream().filter(p -> p.status() == s).toList();
            byStatus.put(s.name(), new Total(of.size(), sum(of)));
        }
        List<Supplier> suppliers = inRange.stream().filter(p -> p.status() == PurchaseStatus.RECEIVED)
                .collect(Collectors.groupingBy(p -> Objects.requireNonNullElse(Clip.text(p.supplierName(), 80), "")))
                .entrySet().stream()
                .map(e -> new Supplier(e.getKey(), e.getValue().size(), sum(e.getValue())))
                .sorted(Comparator.comparing(Supplier::amount).reversed())
                .limit(5).toList();
        List<Row> latest = inRange.stream()
                .sorted(Comparator.comparing(PurchaseResponse::purchaseDate).thenComparing(PurchaseResponse::id).reversed())
                .limit(MAX_ROWS)
                .map(p -> new Row(Clip.text(p.supplierName(), 80), Clip.text(p.invoiceNumber(), 40), p.purchaseDate(),
                        p.totalAmount(), p.status(), p.itemCount()))
                .toList();
        return new Result(from, to, inRange.size(), byStatus, suppliers, latest);
    }

    private static BigDecimal sum(List<PurchaseResponse> list) {
        return list.stream().map(PurchaseResponse::totalAmount).filter(Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    record Total(int count, BigDecimal amount) {
    }

    record Supplier(String supplier, int purchases, BigDecimal amount) {
    }

    record Row(String supplier, String invoiceNumber, LocalDate date, BigDecimal total, PurchaseStatus status,
               int units) {
    }

    record Result(LocalDate from, LocalDate to, int purchases, Map<String, Total> byStatus,
                  List<Supplier> topSuppliers, List<Row> latest) {
    }
}
