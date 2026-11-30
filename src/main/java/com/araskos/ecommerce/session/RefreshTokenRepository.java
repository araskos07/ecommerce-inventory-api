package com.araskos.ecommerce.session;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;

public interface RefreshTokenRepository extends JpaRepository<RefreshToken, String> {

    /** Marks the token as used and names its successor, only if nobody used it before. Returns 0 when it was used. */
    @Modifying
    @Query("""
            update RefreshToken r set r.usedAt = :now, r.successorHash = :successor
            where r.tokenHash = :hash and r.usedAt is null
            """)
    int markUsed(@Param("hash") String hash, @Param("now") LocalDateTime now, @Param("successor") String successor);

    /**
     * Accepts a just-replaced token one more time: it was used after {@code since}, has not had its second chance
     * yet, and the token that replaced it is still unused. Returns 0 when any of that does not hold.
     */
    @Modifying
    @Query("""
            update RefreshToken r set r.graceUsedAt = :now
            where r.tokenHash = :hash and r.graceUsedAt is null and r.usedAt >= :since
              and exists (select n.tokenHash from RefreshToken n where n.tokenHash = r.successorHash and n.usedAt is null)
            """)
    int useGrace(@Param("hash") String hash, @Param("now") LocalDateTime now, @Param("since") LocalDateTime since);

    /** Tokens of the sessions the nightly clean-up is about to remove. */
    @Modifying
    @Query("""
            delete from RefreshToken r where r.sessionId in
            (select s.id from UserSession s where s.expiresAt < :before or s.revokedAt < :before)
            """)
    int deleteForSessionsOlderThan(@Param("before") LocalDateTime before);
}
