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

    List<User> findAllByRoleInAndDeletedAtIsNull(java.util.Collection<Role> roles);

    @org.springframework.data.jpa.repository.Query("""
            select u from User u where u.deletedAt is null and u.role = com.araskos.ecommerce.user.Role.CUSTOMER
              and (lower(concat(u.firstName, ' ', u.lastName)) like concat('%', :q, '%')
                   or lower(u.email) like concat('%', :q, '%') or u.phone like concat('%', :q, '%'))
            order by u.lastName
            """)
    List<User> searchCustomers(@org.springframework.data.repository.query.Param("q") String q,
                               org.springframework.data.domain.Pageable pageable);
}
