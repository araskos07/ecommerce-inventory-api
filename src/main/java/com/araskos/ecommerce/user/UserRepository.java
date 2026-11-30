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

    /** Locks the active accounts with this role until the transaction ends, so role checks cannot interleave. */
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @org.springframework.data.jpa.repository.Query(
            "select u from User u where u.role = :role and u.deletedAt is null order by u.id")
    List<User> lockActiveByRole(@org.springframework.data.repository.query.Param("role") Role role);

    /**
     * Stores the sign-in time without writing the rest of the row, and only while the account is still
     * the version that was checked. Returns 0 when the account changed in the meantime.
     */
    @org.springframework.data.jpa.repository.Modifying
    @org.springframework.data.jpa.repository.Query("""
            update User u set u.lastLoginAt = :at
            where u.id = :id and u.version = :version and u.deletedAt is null
            """)
    int recordLogin(@org.springframework.data.repository.query.Param("id") Long id,
                    @org.springframework.data.repository.query.Param("version") Long version,
                    @org.springframework.data.repository.query.Param("at") java.time.LocalDateTime at);

    List<User> findAllByRoleNotAndDeletedAtIsNullOrderByRoleAscLastNameAsc(Role role);

    List<User> findAllByRoleInAndDeletedAtIsNull(java.util.Collection<Role> roles);

    @org.springframework.data.jpa.repository.Query("""
            select u from User u where u.deletedAt is null and u.role = com.araskos.ecommerce.user.Role.CUSTOMER
              and (concat(u.firstName, ' ', u.lastName) ilike concat('%', :q, '%') escape '\\'
                   or u.email ilike concat('%', :q, '%') escape '\\' or u.phone like concat('%', :q, '%') escape '\\')
            order by u.lastName
            """)
    List<User> searchCustomers(@org.springframework.data.repository.query.Param("q") String q,
                               org.springframework.data.domain.Pageable pageable);
}
