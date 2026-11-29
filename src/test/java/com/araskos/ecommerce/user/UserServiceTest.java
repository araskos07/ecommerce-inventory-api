package com.araskos.ecommerce.user;

import com.araskos.ecommerce.common.DuplicateResourceException;
import com.araskos.ecommerce.user.dto.CreateUserRequest;
import com.araskos.ecommerce.user.dto.UserResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class UserServiceTest {

    @Mock
    private UserRepository userRepository;

    private final PasswordEncoder passwordEncoder = new BCryptPasswordEncoder();
    private UserService userService;

    @BeforeEach
    void setUp() {
        userService = new UserService(userRepository, passwordEncoder, org.mockito.Mockito.mock(com.araskos.ecommerce.audit.AuditService.class));
    }

    @Test
    void createStoresOnlyAHashOfThePassword() {
        when(userRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));

        UserResponse response = userService.create(new CreateUserRequest(
                "Anna", "Nowak", " Anna.Nowak@Example.com ", "+48 501 234 567", "Secret123!", null));

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(captor.capture());
        User saved = captor.getValue();
        assertThat(saved.getPasswordHash()).isNotEqualTo("Secret123!");
        assertThat(passwordEncoder.matches("Secret123!", saved.getPasswordHash())).isTrue();
        assertThat(saved.getEmail()).isEqualTo("anna.nowak@example.com");
        assertThat(saved.getPhone()).isEqualTo("+48501234567");
        assertThat(response.role()).isEqualTo(Role.CUSTOMER);
    }

    @Test
    void createRejectsAnEmailThatIsAlreadyRegistered() {
        when(userRepository.existsByEmailIgnoreCaseAndDeletedAtIsNull("anna.nowak@example.com")).thenReturn(true);

        assertThatThrownBy(() -> userService.create(new CreateUserRequest(
                "Anna", "Nowak", "anna.nowak@example.com", null, "Secret123!", null)))
                .isInstanceOf(DuplicateResourceException.class);
        verify(userRepository, never()).save(any());
    }
}
