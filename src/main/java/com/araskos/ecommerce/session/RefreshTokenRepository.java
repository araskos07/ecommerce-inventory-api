package com.araskos.ecommerce.session;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;

public interface RefreshTokenRepository extends JpaRepository<RefreshToken, String> {

    /** Marks the token as used, only if nobody used it before. Returns 0 when it was already used. */
    @Modifying
    @Query("update RefreshToken r set r.usedAt = :now where r.tokenHash = :hash and r.usedAt is null")
    int markUsed(@Param("hash") String hash, @Param("now") LocalDateTime now);

    /** Tokens of the sessions the nightly clean-up is about to remove. */
    @Modifying
    @Query("""
            delete from RefreshToken r where r.sessionId in
            (select s.id from UserSession s where s.expiresAt < :before or s.revokedAt < :before)
            """)
    int deleteForSessionsOlderThan(@Param("before") LocalDateTime before);
}
