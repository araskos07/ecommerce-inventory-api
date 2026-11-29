package com.araskos.ecommerce.settings;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/** Approval rules. Every signed-in staff member can read them (the forms explain when approval kicks in). */
@RestController
@RequestMapping("/api/settings/approval-rules")
@RequiredArgsConstructor
public class SettingsController {

    private final SettingsService settingsService;

    @GetMapping
    public ApprovalRules get() {
        return settingsService.approvalRules();
    }

    @PutMapping
    @PreAuthorize("hasAuthority('SETTINGS_MANAGE')")
    public ApprovalRules update(@Valid @RequestBody SettingsService.RulesRequest request) {
        return settingsService.update(request);
    }
}
