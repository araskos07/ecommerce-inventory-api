package com.araskos.ecommerce.auth.reset;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;

public interface PasswordResetLinkRepository extends JpaRepository<PasswordResetLink, String> {

    /** Uses the link, only while it is open. Returns 0 when it was used, replaced or has expired. */
    @Modifying
    @Query("""
            update PasswordResetLink l set l.usedAt = :now
            where l.tokenHash = :hash and l.usedAt is null and l.expiresAt > :now
            """)
    int use(@Param("hash") String hash, @Param("now") LocalDateTime now);

    /** Closes every open link of this person, when a newer one is made or one of them is used. */
    @Modifying
    @Query("update PasswordResetLink l set l.usedAt = :now where l.userId = :userId and l.usedAt is null")
    int closeOpenFor(@Param("userId") Long userId, @Param("now") LocalDateTime now);

    @Modifying
    @Query("delete from PasswordResetLink l where l.expiresAt < :before")
    int deleteExpiredBefore(@Param("before") LocalDateTime before);
}
