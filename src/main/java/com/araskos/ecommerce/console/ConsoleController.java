package com.araskos.ecommerce.console;

import com.araskos.ecommerce.approval.ApprovalRequestRepository;
import com.araskos.ecommerce.approval.ApprovalStatus;
import com.araskos.ecommerce.audit.AuditService;
import com.araskos.ecommerce.settings.ApprovalRules;
import com.araskos.ecommerce.settings.SettingsService;
import com.araskos.ecommerce.user.Role;
import com.araskos.ecommerce.user.User;
import com.araskos.ecommerce.user.UserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.*;

/** One call for the owner console's overview page. */
@io.swagger.v3.oas.annotations.tags.Tag(name = "Console")
@RestController
@RequestMapping("/api/console")
@PreAuthorize("hasAuthority('STAFF_MANAGE')")
@RequiredArgsConstructor
public class ConsoleController {

    private final UserRepository userRepository;
    private final ApprovalRequestRepository approvalRepository;
    private final AuditService auditService;
    private final SettingsService settingsService;

    @io.swagger.v3.oas.annotations.Operation(summary = "Get the owner overview")
    @GetMapping("/overview")
    @Transactional(readOnly = true)
    public Overview overview() {
        List<User> staff = userRepository.findAllByRoleNotAndDeletedAtIsNullOrderByRoleAscLastNameAsc(Role.CUSTOMER);
        Map<Role, Long> byRole = new EnumMap<>(Role.class);
        for (Role role : Role.values()) {
            if (role.isStaff()) {
                byRole.put(role, staff.stream().filter(u -> u.getRole() == role).count());
            }
        }
        LocalDateTime now = LocalDateTime.now();
        List<StaffActivity> activity = staff.stream()
                .sorted(Comparator.comparing(User::getLastLoginAt, Comparator.nullsLast(Comparator.reverseOrder())))
                .map(u -> new StaffActivity(u.getId(), u.getFullName(), u.getRole(), u.getRole().label(), u.getLastLoginAt()))
                .toList();
        return new Overview(
                staff.size(), byRole,
                approvalRepository.countByStatus(ApprovalStatus.PENDING),
                approvalRepository.countByStatusAndDecidedAtAfter(ApprovalStatus.APPROVED, now.minusDays(30)),
                approvalRepository.countByStatusAndDecidedAtAfter(ApprovalStatus.REJECTED, now.minusDays(30)),
                auditService.countSince(now.minusHours(24)),
                settingsService.approvalRules(),
                activity,
                auditService.search(null, null, PageRequest.of(0, 8,
                        Sort.by(Sort.Direction.DESC, "createdAt").and(Sort.by(Sort.Direction.DESC, "id")))).content());
    }

    public record Overview(int staffCount, Map<Role, Long> staffByRole, long pendingApprovals,
                           long approvedLast30Days, long rejectedLast30Days, long auditEventsLast24h,
                           ApprovalRules rules, List<StaffActivity> staff, List<AuditService.AuditEntry> recentActivity) {
    }

    public record StaffActivity(Long id, String name, Role role, String roleLabel, LocalDateTime lastLoginAt) {
    }
}
