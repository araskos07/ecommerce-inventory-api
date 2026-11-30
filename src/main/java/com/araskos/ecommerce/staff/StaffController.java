package com.araskos.ecommerce.staff;

import com.araskos.ecommerce.user.Permission;
import com.araskos.ecommerce.user.Role;
import com.araskos.ecommerce.user.dto.UserResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.Arrays;
import java.util.List;
import java.util.Set;

@io.swagger.v3.oas.annotations.tags.Tag(name = "Staff")
@RestController
@RequestMapping("/api/staff")
@PreAuthorize("hasAuthority('STAFF_MANAGE')")
@RequiredArgsConstructor
public class StaffController {

    private final StaffService staffService;

    @io.swagger.v3.oas.annotations.Operation(summary = "List staff accounts")
    @GetMapping
    public List<UserResponse> getAll() {
        return staffService.getAll();
    }

    /** What each role may do, so the console can show it next to the role picker. */
    @io.swagger.v3.oas.annotations.Operation(summary = "List staff roles and permissions")
    @GetMapping("/roles")
    public List<RoleInfo> roles() {
        return Arrays.stream(Role.values()).filter(Role::isStaff)
                .map(r -> new RoleInfo(r, r.label(), r.permissions())).toList();
    }

    @io.swagger.v3.oas.annotations.Operation(summary = "Create a staff account")
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public UserResponse create(@Valid @RequestBody StaffService.StaffRequest request) {
        return staffService.create(request);
    }

    @io.swagger.v3.oas.annotations.Operation(summary = "Change a staff role")
    @PutMapping("/{id}/role")
    public UserResponse changeRole(@PathVariable Long id, @Valid @RequestBody StaffService.RoleRequest request) {
        return staffService.changeRole(id, request.role());
    }

    @io.swagger.v3.oas.annotations.Operation(summary = "Create a password reset link for a staff member",
            description = "Single use, valid for one hour. The token is shown only in this answer; the link is "
                    + "<site>/#/reset/<token>. Using it sets a new password and ends all their sessions.")
    @PostMapping("/{id}/password-reset-link")
    @ResponseStatus(HttpStatus.CREATED)
    public com.araskos.ecommerce.auth.reset.PasswordResetService.Link createResetLink(@PathVariable Long id) {
        return staffService.createResetLink(id);
    }

    @io.swagger.v3.oas.annotations.Operation(summary = "List staff with two-step sign-in")
    @GetMapping("/two-factor")
    public List<Long> twoFactorEnabled() {
        return staffService.twoFactorEnabled();
    }

    @io.swagger.v3.oas.annotations.Operation(summary = "Reset a staff member's two-step sign-in",
            description = "Removes their authenticator and recovery codes and ends all their sessions")
    @PostMapping("/{id}/two-factor/reset")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void resetTwoFactor(@PathVariable Long id) {
        staffService.resetTwoFactor(id);
    }

    @io.swagger.v3.oas.annotations.Operation(summary = "Deactivate a staff account")
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deactivate(@PathVariable Long id) {
        staffService.deactivate(id);
    }

    public record RoleInfo(Role role, String label, Set<Permission> permissions) {
    }
}
