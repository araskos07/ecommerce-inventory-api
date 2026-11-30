package com.araskos.ecommerce.auth.twofactor;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface TwoFactorSecretRepository extends JpaRepository<TwoFactorSecret, Long> {

    /** Takes the step of an accepted code, only if no code of that step or a later one was accepted before. */
    @Modifying
    @Query("update TwoFactorSecret s set s.lastUsedStep = :step where s.userId = :userId and s.lastUsedStep < :step")
    int useStep(@Param("userId") Long userId, @Param("step") long step);

    /** Puts a new secret into a setup that is not confirmed yet; 0 when two-step sign-in is already on. */
    @Modifying
    @Query("""
            update TwoFactorSecret s set s.secretCipher = :cipher, s.lastUsedStep = 0, s.createdAt = :now
            where s.userId = :userId and s.enabledAt is null
            """)
    int replacePending(@Param("userId") Long userId, @Param("cipher") String cipher, @Param("now") java.time.LocalDateTime now);

    /** Turns on exactly the secret that was checked, only while it is still the pending one. */
    @Modifying
    @Query("""
            update TwoFactorSecret s set s.enabledAt = :now
            where s.userId = :userId and s.enabledAt is null and s.secretCipher = :cipher
            """)
    int enable(@Param("userId") Long userId, @Param("cipher") String cipher, @Param("now") java.time.LocalDateTime now);

    @Query("select s.userId from TwoFactorSecret s where s.enabledAt is not null")
    List<Long> enabledUserIds();
}
