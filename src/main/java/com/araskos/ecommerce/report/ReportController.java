package com.araskos.ecommerce.report;

import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;

@io.swagger.v3.oas.annotations.tags.Tag(name = "Report")
@RestController
@PreAuthorize("hasAuthority('REPORTS_VIEW')")
@RequestMapping("/api/reports")
@RequiredArgsConstructor
public class ReportController {

    private final ReportService reportService;

    /** e.g. /api/reports/sales?from=2026-01-01&to=2026-11-30 (defaults to the last 90 days) */
    @io.swagger.v3.oas.annotations.Operation(summary = "Get a sales report for a date range")
    @GetMapping("/sales")
    public SalesReport sales(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                             @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        LocalDate end = to != null ? to : LocalDate.now();
        return reportService.sales(from != null ? from : end.minusDays(89), end);
    }

    @io.swagger.v3.oas.annotations.Operation(summary = "Export sales lines as CSV")
    @GetMapping(value = "/sales.csv", produces = "text/csv")
    public ResponseEntity<String> salesCsv(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                           @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                           @RequestParam(required = false) String lang,
                                           @RequestHeader(value = "Accept-Language", required = false) String acceptLanguage) {
        LocalDate end = to != null ? to : LocalDate.now();
        LocalDate start = from != null ? from : end.minusDays(89);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"sales-%s-to-%s.csv\"".formatted(start, end))
                .contentType(new MediaType("text", "csv", java.nio.charset.StandardCharsets.UTF_8))
                .body(com.araskos.ecommerce.common.CsvTranslations.localize(reportService.salesCsv(start, end), lang, acceptLanguage));
    }
}
