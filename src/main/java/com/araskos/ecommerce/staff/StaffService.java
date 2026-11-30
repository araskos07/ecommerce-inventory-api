package com.araskos.ecommerce.staff;

import com.araskos.ecommerce.audit.AuditService;
import com.araskos.ecommerce.common.BusinessException;
import com.araskos.ecommerce.security.Actor;
import com.araskos.ecommerce.user.Role;
import com.araskos.ecommerce.user.User;
import com.araskos.ecommerce.user.UserRepository;
import com.araskos.ecommerce.user.UserService;
import com.araskos.ecommerce.user.dto.CreateUserRequest;
import com.araskos.ecommerce.user.dto.UserResponse;
import jakarta.validation.constraints.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Objects;

/**
 * The owner's team management. Guard rails: the shop always keeps at least one owner,
 * and nobody can demote or deactivate themselves by accident.
 */
@Service
@RequiredArgsConstructor
public class StaffService {

    private final UserRepository userRepository;
    private final UserService userService;
    private final AuditService auditService;
    private final com.araskos.ecommerce.config.DemoGuard demoGuard;
    private final com.araskos.ecommerce.session.SessionService sessionService;
    private final com.araskos.ecommerce.auth.twofactor.TwoFactorService twoFactorService;
    private final com.araskos.ecommerce.auth.reset.PasswordResetService passwordResets;

    @Transactional(readOnly = true)
    public List<UserResponse> getAll() {
        return userRepository.findAllByRoleNotAndDeletedAtIsNullOrderByRoleAscLastNameAsc(Role.CUSTOMER)
                .stream().map(UserResponse::from).toList();
    }

    @Transactional
    public UserResponse create(StaffRequest request) {
        com.araskos.ecommerce.auth.PasswordPolicy.check(request.password(), request.email());
        ensureStaffRole(request.role());
        UserResponse created = userService.create(new CreateUserRequest(request.firstName(), request.lastName(),
                request.email(), request.phone(), request.password(), request.role()));
        auditService.record("staff.create", "User", created.id(),
                "Added %s as %s".formatted(created.fullName(), request.role().label()));
        return created;
    }

    @Transactional
    public UserResponse changeRole(Long id, Role role) {
        ensureStaffRole(role);
        User user = findStaff(id);
        if (user.getRole() == role) {
            return UserResponse.from(user);
        }
        if (Objects.equals(user.getId(), Actor.id())) {
            throw new BusinessException("You cannot change your own role");
        }
        demoGuard.protect(user);
        if (user.getRole() == Role.OWNER) {
            ensureAnotherOwner();
        }
        Role before = user.getRole();
        user.setRole(role);
        auditService.record("staff.role", "User", id,
                "%s: %s to %s".formatted(user.getFullName(), before.label(), role.label()));
        if (twoFactorService.required(user)) {
            // The new role needs two-step sign-in: sessions opened with the password alone end now (account row
            // first, then the sessions, as everywhere else)
            userRepository.saveAndFlush(user);
            int ended = sessionService.endWithoutSecondFactor(user.getId(), "TWO_FACTOR_REQUIRED");
            if (ended > 0) {
                auditService.record("security.session", "User", id,
                        "Ended %d sessions of %s opened without two-step sign-in".formatted(ended, user.getFullName()));
            }
        }
        return UserResponse.from(user);
    }

    @Transactional
    public void deactivate(Long id) {
        User user = findStaff(id);
        if (Objects.equals(user.getId(), Actor.id())) {
            throw new BusinessException("You cannot deactivate your own account");
        }
        demoGuard.protect(user);
        if (user.getRole() == Role.OWNER) {
            ensureAnotherOwner();
        }
        user.markDeleted();
        // Account row before session rows, the same order as sign-in and password changes, so these never deadlock
        userRepository.saveAndFlush(user);
        sessionService.endAll(user.getId(), "ACCOUNT_DEACTIVATED");
        auditService.record("staff.deactivate", "User", id, "Deactivated " + user.getFullName());
    }

    /**
     * A single-use link, valid for an hour, with which the staff member sets a new password themselves. The owner
     * hands it over; nobody but that person ever knows the new password. Using it ends all their sessions.
     */
    @Transactional
    public com.araskos.ecommerce.auth.reset.PasswordResetService.Link createResetLink(Long id) {
        User user = findStaff(id);
        if (Objects.equals(user.getId(), Actor.id())) {
            throw new BusinessException("Use the change my password flow (/api/auth/password) with your current password to change your own password");
        }
        demoGuard.protect(user);
        var link = passwordResets.issue(user, Actor.id());
        auditService.record("staff.password-link", "User", id, "Created a password reset link for " + user.getFullName());
        return link;
    }

    /**
     * Removes a staff member's authenticator and recovery codes, for example after a lost phone, and signs them out
     * everywhere. An owner then has to set up a new authenticator at the next sign-in.
     */
    @Transactional
    public void resetTwoFactor(Long id) {
        User user = findStaff(id);
        if (Objects.equals(user.getId(), Actor.id())) {
            throw new BusinessException("Another owner has to reset your two-step sign-in");
        }
        demoGuard.protect(user);
        if (!twoFactorService.remove(user.getId())) {
            throw new BusinessException("Two-step sign-in is not on for this account");
        }
        sessionService.endAll(user.getId(), "TWO_FACTOR_RESET");
        auditService.record("staff.two-factor", "User", id, "Reset two-step sign-in for " + user.getFullName());
    }

    /** Staff members whose two-step sign-in is on, for the team page. */
    @Transactional(readOnly = true)
    public List<Long> twoFactorEnabled() {
        return twoFactorService.enabledUserIds();
    }

    private User findStaff(Long id) {
        User user = userService.findActive(id);
        if (!user.getRole().isStaff()) {
            throw new BusinessException("This user is a customer, not a staff member");
        }
        return user;
    }

    private void ensureStaffRole(Role role) {
        if (role == null || !role.isStaff()) {
            throw new IllegalArgumentException("Choose a staff role: OWNER, MANAGER, WAREHOUSE or SALES");
        }
    }

    private void ensureAnotherOwner() {
        // Lock the owner rows first. Two owners demoting or deactivating each other at the same moment
        // then run one after the other, and the second one counts after the first has committed.
        userRepository.lockActiveByRole(Role.OWNER);
        if (userRepository.countByRoleAndDeletedAtIsNull(Role.OWNER) <= 1) {
            throw new BusinessException("The shop needs at least one owner");
        }
    }

    public record StaffRequest(
            @NotBlank(message = "First name is required") @Size(max = 60) String firstName,
            @NotBlank(message = "Last name is required") @Size(max = 60) String lastName,
            @NotBlank(message = "Email is required") @Email(message = "Email is not valid") @Size(max = 120) String email,
            @Pattern(regexp = "^\\+?[0-9 ]{7,20}$", message = "Phone number is not valid") String phone,
            @NotBlank(message = "Password is required") @Size(min = 8, max = 72, message = "Password must be 8-72 characters") String password,
            @NotNull(message = "Role is required") Role role) {
    }

    public record RoleRequest(@NotNull Role role) {
    }
}
