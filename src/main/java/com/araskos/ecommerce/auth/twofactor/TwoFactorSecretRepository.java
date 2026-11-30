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

    @Query("select s.userId from TwoFactorSecret s where s.enabledAt is not null")
    List<Long> enabledUserIds();
}
