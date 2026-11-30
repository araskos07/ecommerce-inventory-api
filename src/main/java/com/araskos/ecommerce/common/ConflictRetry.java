package com.araskos.ecommerce.common;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;

/**
 * Runs a command in its own transaction and runs it again, at most {@link #RETRIES} more times, when it lost
 * an optimistic-lock race (another request changed the same stock row between our read and our write).
 * <p>
 * Only for commands that are safe to repeat as a whole: every attempt is a fresh transaction that reads the
 * rows again and checks every rule again (stock on hand, approval limits), and a failed attempt leaves
 * nothing behind. The command's input is what the person asked for, not a copy of data they looked at, so a
 * repeat never acts on values they did not see. When the conflict persists, the last failure is thrown and
 * becomes a 409 as before. See ADR 0008.
 */
@Component
public class ConflictRetry {

    /** Further attempts after the first one. */
    public static final int RETRIES = 2;

    private static final Logger log = LoggerFactory.getLogger(ConflictRetry.class);
    private static final long BACKOFF_MILLIS = 25;

    private final TransactionTemplate transaction;

    public ConflictRetry(PlatformTransactionManager transactionManager) {
        this.transaction = new TransactionTemplate(transactionManager);
    }

    public <T> T run(String command, Supplier<T> work) {
        // Inside someone else's transaction a repeat would reuse its outdated rows: leave the decision to it
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            return work.get();
        }
        for (int attempt = 0; ; attempt++) {
            try {
                return transaction.execute(status -> work.get());
            } catch (OptimisticLockingFailureException conflict) {
                if (attempt >= RETRIES) {
                    log.warn("{} still conflicted after {} attempts", command, attempt + 1);
                    throw conflict;
                }
                log.info("{} conflicted with a concurrent change, attempt {} of {}", command, attempt + 1, RETRIES + 1);
                pause(attempt);
            }
        }
    }

    // A short, growing and slightly random pause, so two retrying requests do not collide again
    private static void pause(int attempt) {
        try {
            Thread.sleep(BACKOFF_MILLIS * (attempt + 1) + ThreadLocalRandom.current().nextLong(BACKOFF_MILLIS));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting to retry", e);
        }
    }
}
