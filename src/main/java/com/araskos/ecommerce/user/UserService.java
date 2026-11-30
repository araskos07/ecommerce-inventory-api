package com.araskos.ecommerce.user;

import com.araskos.ecommerce.common.DuplicateResourceException;
import com.araskos.ecommerce.common.ResourceNotFoundException;
import com.araskos.ecommerce.user.dto.CreateUserRequest;
import com.araskos.ecommerce.user.dto.UpdateUserRequest;
import com.araskos.ecommerce.user.dto.UserResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.List;

@Service
@RequiredArgsConstructor
public class UserService {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final com.araskos.ecommerce.audit.AuditService auditService;

    @Transactional(readOnly = true)
    public List<UserResponse> getAll(Role role) {
        List<User> users = role == null
                ? userRepository.findAllByDeletedAtIsNullOrderByIdDesc()
                : userRepository.findAllByRoleAndDeletedAtIsNullOrderByIdDesc(role);
        return users.stream().map(UserResponse::from).toList();
    }

    @Transactional(readOnly = true)
    public long countCustomers() {
        return userRepository.countByRoleAndDeletedAtIsNull(Role.CUSTOMER);
    }

    @Transactional(readOnly = true)
    public UserResponse getById(Long id) {
        return UserResponse.from(findActive(id));
    }

    @Transactional
    public UserResponse create(CreateUserRequest request) {
        String email = normalizeEmail(request.email());
        String phone = normalizePhone(request.phone());
        ensureEmailIsFree(email);
        ensurePhoneIsFree(phone);

        User user = new User();
        user.setFirstName(request.firstName().trim());
        user.setLastName(request.lastName().trim());
        user.setEmail(email);
        user.setPhone(phone);
        Role role = request.role() != null ? request.role() : Role.CUSTOMER;
        if (role.isStaff() && !StringUtils.hasText(request.password())) {
            throw new IllegalArgumentException("Staff accounts need a password");
        }
        // Customers cannot sign in, so they get an unusable random password
        String password = StringUtils.hasText(request.password()) ? request.password() : java.util.UUID.randomUUID() + "!Aa1";
        user.setPasswordHash(passwordEncoder.encode(password));
        user.setRole(role);
        return UserResponse.from(userRepository.save(user));
    }

    @Transactional
    public UserResponse createCustomer(CreateUserRequest request) {
        UserResponse created = create(new CreateUserRequest(request.firstName(), request.lastName(), request.email(),
                request.phone(), null, Role.CUSTOMER));
        auditService.record("customer.create", "User", created.id(), "Added customer " + created.fullName());
        return created;
    }

    @Transactional
    public UserResponse updateCustomer(Long id, UpdateUserRequest request) {
        findCustomer(id);
        UserResponse updated = update(id, new UpdateUserRequest(request.firstName(), request.lastName(),
                request.email(), request.phone(), null));
        auditService.record("customer.update", "User", id, "Updated customer " + updated.fullName());
        return updated;
    }

    @Transactional
    public void deleteCustomer(Long id) {
        User user = findCustomer(id);
        user.markDeleted();
        auditService.record("customer.delete", "User", id, "Removed customer " + user.getFullName());
    }

    public User findCustomer(Long id) {
        User user = findActive(id);
        if (user.getRole() != Role.CUSTOMER) {
            throw new ResourceNotFoundException("Customer not found: " + id);
        }
        return user;
    }

    @Transactional
    public UserResponse update(Long id, UpdateUserRequest request) {
        User user = findActive(id);
        String email = normalizeEmail(request.email());
        String phone = normalizePhone(request.phone());
        if (!email.equalsIgnoreCase(user.getEmail())) {
            ensureEmailIsFree(email);
        }
        if (phone != null && !phone.equals(user.getPhone())) {
            ensurePhoneIsFree(phone);
        }
        user.setFirstName(request.firstName().trim());
        user.setLastName(request.lastName().trim());
        user.setEmail(email);
        user.setPhone(phone);
        if (request.role() != null) {
            user.setRole(request.role());
        }
        return UserResponse.from(user);
    }

    @Transactional
    public void delete(Long id) {
        findActive(id).markDeleted();
    }

    public User findActive(Long id) {
        return userRepository.findByIdAndDeletedAtIsNull(id)
                .orElseThrow(() -> new ResourceNotFoundException("User not found: " + id));
    }

    private void ensureEmailIsFree(String email) {
        if (userRepository.existsByEmailIgnoreCaseAndDeletedAtIsNull(email)) {
            throw new DuplicateResourceException("Email is already registered: " + email);
        }
    }

    private void ensurePhoneIsFree(String phone) {
        if (phone != null && userRepository.existsByPhoneAndDeletedAtIsNull(phone)) {
            throw new DuplicateResourceException("Phone number is already registered: " + phone);
        }
    }

    private String normalizeEmail(String email) {
        return email.trim().toLowerCase(java.util.Locale.ROOT);
    }

    private String normalizePhone(String phone) {
        return StringUtils.hasText(phone) ? phone.replace(" ", "") : null;
    }
}
