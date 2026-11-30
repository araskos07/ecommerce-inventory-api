package com.araskos.ecommerce.dashboard;

import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@io.swagger.v3.oas.annotations.tags.Tag(name = "Dashboard")
@RestController
@PreAuthorize("hasAuthority('DASHBOARD_VIEW')")
@RequestMapping("/api/dashboard")
@RequiredArgsConstructor
public class DashboardController {

    private final DashboardService dashboardService;

    @io.swagger.v3.oas.annotations.Operation(summary = "Get dashboard totals")
    @GetMapping
    public DashboardResponse getSummary() {
        return dashboardService.getSummary();
    }
}
