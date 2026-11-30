package com.araskos.ecommerce.session;

import com.araskos.ecommerce.throttle.CounterStore;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;

/**
 * Keeps the security tables small: ended sessions go after 30 days, failed sign-ins that name no account
 * after 30, every other sign-in attempt after 90, and sign-in and request counters a day after their last
 * window, and assistant token reservations whose calls never finished. With several instances only one of them runs it each night (a lock row in the shedlock table).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SessionMaintenance {

    static final Duration SESSIONS_KEPT = Duration.ofDays(30);
    static final Duration ANONYMOUS_FAILURES_KEPT = Duration.ofDays(30);
    static final Duration ATTEMPTS_KEPT = Duration.ofDays(90);
    static final Duration COUNTERS_KEPT = Duration.ofDays(1);

    private final UserSessionRepository sessions;
    private final RefreshTokenRepository refreshTokens;
    private final com.araskos.ecommerce.auth.reset.PasswordResetLinkRepository resetLinks;
    private final SignInAttemptRepository attempts;
    private final CounterStore counters;
    private final TransactionTemplate transactions;
    private final com.araskos.ecommerce.assistant.AssistantUsage assistantUsage;

    @Scheduled(cron = "0 30 3 * * *")
    @SchedulerLock(name = "session-maintenance", lockAtMostFor = "PT30M", lockAtLeastFor = "PT1M")
    public void cleanUp() {
        com.araskos.ecommerce.security.Actor.runAsSystem(this::cleanUpAsSystem);
    }

    private void cleanUpAsSystem() {
        LocalDateTime now = LocalDateTime.now();
        int[] removed = transactions.execute(status -> {
            // The refresh tokens of a session go first (the foreign key also cascades; this keeps it explicit)
            refreshTokens.deleteForSessionsOlderThan(now.minus(SESSIONS_KEPT));
            // Expired password reset links are of no use; keep them as long as ended sessions
            resetLinks.deleteExpiredBefore(now.minus(SESSIONS_KEPT));
            return new int[]{
                    sessions.deleteOlderThan(now.minus(SESSIONS_KEPT)),
                    attempts.deleteAnonymousFailuresOlderThan(now.minus(ANONYMOUS_FAILURES_KEPT)),
                    attempts.deleteOlderThan(now.minus(ATTEMPTS_KEPT))};
        });
        int oldCounters = counters.removeOlderThan(Instant.now().minus(COUNTERS_KEPT));
        // Assistant token reservations of calls that never finished
        assistantUsage.releaseStale();
        log.info("Security clean-up: removed {} old sessions, {} old sign-in attempts and {} old counters",
                removed[0], removed[1] + removed[2], oldCounters);
    }
}
