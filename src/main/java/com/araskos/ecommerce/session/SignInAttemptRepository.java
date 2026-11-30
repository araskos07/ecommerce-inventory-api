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

    /** Attempts since then; a row of refused attempts counts as many as it stands for. */
    @Query("select coalesce(sum(a.attemptCount), 0) from SignInAttempt a where a.success = :success and a.createdAt > :since")
    long countAttempts(@Param("success") boolean success, @Param("since") LocalDateTime since);

    @Modifying
    @Query("delete from SignInAttempt a where a.createdAt < :before")
    int deleteOlderThan(@Param("before") LocalDateTime before);

    /** Failed attempts that name no account: typos and guessed addresses, of no use after a short while. */
    @Modifying
    @Query("delete from SignInAttempt a where a.userId is null and a.success = false and a.createdAt < :before")
    int deleteAnonymousFailuresOlderThan(@Param("before") LocalDateTime before);
}
