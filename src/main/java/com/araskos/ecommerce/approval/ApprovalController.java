package com.araskos.ecommerce.approval;

import com.araskos.ecommerce.approval.dto.ApprovalResponse;
import com.araskos.ecommerce.security.Actor;
import com.araskos.ecommerce.user.Permission;
import jakarta.validation.constraints.Size;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/approvals")
@RequiredArgsConstructor
public class ApprovalController {

    private final ApprovalDecisionService decisions;

    /** Deciders see every request; everyone else only sees the ones they raised. */
    @GetMapping
    public List<ApprovalResponse> list(@RequestParam(required = false) ApprovalStatus status) {
        return decisions.find(status, !Actor.can(Permission.APPROVALS_DECIDE));
    }

    @GetMapping("/pending-count")
    @PreAuthorize("hasAuthority('APPROVALS_DECIDE')")
    public Map<String, Long> pendingCount() {
        return Map.of("pending", decisions.pendingCount());
    }

    @PostMapping("/{id}/approve")
    @PreAuthorize("hasAuthority('APPROVALS_DECIDE')")
    public ApprovalResponse approve(@PathVariable Long id, @Valid @RequestBody(required = false) DecisionRequest body) {
        return decisions.approve(id, body != null ? body.note() : null);
    }

    @PostMapping("/{id}/reject")
    @PreAuthorize("hasAuthority('APPROVALS_DECIDE')")
    public ApprovalResponse reject(@PathVariable Long id, @Valid @RequestBody(required = false) DecisionRequest body) {
        return decisions.reject(id, body != null ? body.note() : null);
    }

    public record DecisionRequest(@Size(max = 300) String note) {
    }
}
