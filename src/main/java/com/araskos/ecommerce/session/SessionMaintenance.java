package com.araskos.ecommerce.session;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/** Keeps the security tables small: ended sessions go after 30 days, sign-in attempts after 90. */
@Slf4j
@Component
@RequiredArgsConstructor
public class SessionMaintenance {

    private final UserSessionRepository sessions;
    private final SignInAttemptRepository attempts;

    @Scheduled(cron = "0 30 3 * * *")
    @Transactional
    public void cleanUp() {
        LocalDateTime now = LocalDateTime.now();
        int oldSessions = sessions.deleteOlderThan(now.minusDays(30));
        int oldAttempts = attempts.deleteOlderThan(now.minusDays(90));
        log.info("Security clean-up: removed {} old sessions and {} old sign-in attempts", oldSessions, oldAttempts);
    }
}
