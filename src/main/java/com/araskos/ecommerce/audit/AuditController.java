package com.araskos.ecommerce.audit;

import com.araskos.ecommerce.common.PageResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/** The audit trail: e.g. /api/audit?action=approval&search=anna&page=0 */
@io.swagger.v3.oas.annotations.tags.Tag(name = "Audit")
@RestController
@RequestMapping("/api/audit")
@PreAuthorize("hasAuthority('AUDIT_VIEW')")
@RequiredArgsConstructor
public class AuditController {

    private final AuditService auditService;

    @io.swagger.v3.oas.annotations.Operation(summary = "Search audit entries")
    @GetMapping
    public PageResponse<AuditService.AuditEntry> search(@RequestParam(required = false) String action,
                                                        @RequestParam(required = false) String search,
                                                        @RequestParam(defaultValue = "0") int page,
                                                        @RequestParam(defaultValue = "30") int size) {
        return auditService.search(action, search, PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 100),
                Sort.by(Sort.Direction.DESC, "createdAt").and(Sort.by(Sort.Direction.DESC, "id"))));
    }
}
