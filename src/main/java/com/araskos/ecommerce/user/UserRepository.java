package com.araskos.ecommerce.user;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface UserRepository extends JpaRepository<User, Long> {

    List<User> findAllByDeletedAtIsNullOrderByIdDesc();

    List<User> findAllByRoleAndDeletedAtIsNullOrderByIdDesc(Role role);

    Optional<User> findByIdAndDeletedAtIsNull(Long id);

    Optional<User> findByEmailIgnoreCaseAndDeletedAtIsNull(String email);

    boolean existsByEmailIgnoreCaseAndDeletedAtIsNull(String email);

    boolean existsByPhoneAndDeletedAtIsNull(String phone);

    long countByRoleAndDeletedAtIsNull(Role role);

    List<User> findAllByRoleNotAndDeletedAtIsNullOrderByRoleAscLastNameAsc(Role role);
}
