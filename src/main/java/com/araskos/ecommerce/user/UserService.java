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

    @Transactional(readOnly = true)
    public List<UserResponse> getAll(Role role) {
        List<User> users = role == null
                ? userRepository.findAllByDeletedAtIsNullOrderByIdDesc()
                : userRepository.findAllByRoleAndDeletedAtIsNullOrderByIdDesc(role);
        return users.stream().map(UserResponse::from).toList();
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
        user.setPasswordHash(passwordEncoder.encode(request.password()));
        user.setRole(request.role() != null ? request.role() : Role.CUSTOMER);
        return UserResponse.from(userRepository.save(user));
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
        return email.trim().toLowerCase();
    }

    private String normalizePhone(String phone) {
        return StringUtils.hasText(phone) ? phone.replace(" ", "") : null;
    }
}
