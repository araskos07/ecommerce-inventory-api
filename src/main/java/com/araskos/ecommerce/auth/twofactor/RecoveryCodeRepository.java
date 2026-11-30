package com.araskos.ecommerce.auth.twofactor;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;

public interface RecoveryCodeRepository extends JpaRepository<RecoveryCode, Long> {

    /** Uses a code of this person, only if it was not used before. */
    @Modifying
    @Query("update RecoveryCode c set c.usedAt = :now where c.userId = :userId and c.codeHash = :hash and c.usedAt is null")
    int use(@Param("userId") Long userId, @Param("hash") String hash, @Param("now") LocalDateTime now);

    @Query("select count(c) from RecoveryCode c where c.userId = :userId and c.usedAt is null")
    long countUnused(@Param("userId") Long userId);

    @Modifying
    @Query("delete from RecoveryCode c where c.userId = :userId")
    int deleteForUser(@Param("userId") Long userId);
}
