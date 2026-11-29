package com.araskos.ecommerce.session;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;

public interface SignInAttemptRepository extends JpaRepository<SignInAttempt, Long> {

    @Query("""
            select a from SignInAttempt a
            where (:failedOnly = false or a.success = false)
            order by a.createdAt desc, a.id desc
            """)
    Page<SignInAttempt> search(@Param("failedOnly") boolean failedOnly, Pageable pageable);

    long countBySuccessAndCreatedAtAfter(boolean success, LocalDateTime since);

    @Modifying
    @Query("delete from SignInAttempt a where a.createdAt < :before")
    int deleteOlderThan(@Param("before") LocalDateTime before);
}
