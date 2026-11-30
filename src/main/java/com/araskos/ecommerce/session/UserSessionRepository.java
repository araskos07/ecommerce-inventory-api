package com.araskos.ecommerce.session;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

public interface UserSessionRepository extends JpaRepository<UserSession, String> {

    @Query("""
            select s from UserSession s
            where s.revokedAt is null and s.expiresAt > :now
            order by s.lastSeenAt desc
            """)
    List<UserSession> findActive(@Param("now") LocalDateTime now);

    @Query("""
            select s from UserSession s
            where s.userId = :userId and s.revokedAt is null and s.expiresAt > :now
            order by s.lastSeenAt desc
            """)
    List<UserSession> findActiveByUser(@Param("userId") Long userId, @Param("now") LocalDateTime now);

    /** Records activity at most once a minute per session, so busy pages do not write on every request. */
    @Modifying
    @Transactional
    @Query("update UserSession s set s.lastSeenAt = :now where s.id = :id and s.lastSeenAt < :before")
    int touch(@Param("id") String id, @Param("now") LocalDateTime now, @Param("before") LocalDateTime before);

    /** Records activity of a session that is still open; 0 when it was ended or has expired. */
    @Modifying
    @Query("update UserSession s set s.lastSeenAt = :now where s.id = :id and s.revokedAt is null and s.expiresAt > :now")
    int touchIfOpen(@Param("id") String id, @Param("now") LocalDateTime now);

    /** Ends the open sessions of a person that were opened without a second factor. */
    @Modifying
    @Query("""
            update UserSession s set s.revokedAt = :now, s.revokedReason = :reason
            where s.userId = :userId and s.revokedAt is null and s.secondFactor = false
            """)
    int revokeWithoutSecondFactor(@Param("userId") Long userId, @Param("now") LocalDateTime now, @Param("reason") String reason);

    /** Ends one session unless it has already ended; returns 0 then. */
    @Modifying
    @Query("update UserSession s set s.revokedAt = :now, s.revokedReason = :reason where s.id = :id and s.revokedAt is null")
    int revokeIfOpen(@Param("id") String id, @Param("now") LocalDateTime now, @Param("reason") String reason);

    @Modifying
    @Query("""
            update UserSession s set s.revokedAt = :now, s.revokedReason = :reason
            where s.userId = :userId and s.revokedAt is null
            """)
    int revokeAllForUser(@Param("userId") Long userId, @Param("now") LocalDateTime now, @Param("reason") String reason);

    @Modifying
    @Query("""
            update UserSession s set s.revokedAt = :now, s.revokedReason = :reason
            where s.userId = :userId and s.revokedAt is null and s.id <> :keepId
            """)
    int revokeOthersForUser(@Param("userId") Long userId, @Param("keepId") String keepId,
                            @Param("now") LocalDateTime now, @Param("reason") String reason);

    @Modifying
    @Query("delete from UserSession s where s.expiresAt < :before or s.revokedAt < :before")
    int deleteOlderThan(@Param("before") LocalDateTime before);
}
