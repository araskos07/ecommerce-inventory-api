package com.araskos.ecommerce.assistant;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

/**
 * Token use per person, model and day (UTC) in the assistant_usage table: the only thing the assistant
 * stores. Questions and answers are not kept. Each write is a single statement in its own transaction, so
 * counts are shared by every instance; the same portable SQL runs on PostgreSQL and on the test database.
 * <p>
 * Before every model call the worst case it can cost is reserved: one row in assistant_reservation with an id,
 * the day, the model and an expiry fixed when it is made (this instance's answer time limit plus a margin),
 * written while the day's lock rows in assistant_budget (one for everyone,
 * one for the person) are held, so calls running at the same time on any instance cannot together spend more
 * than the budgets allow. Settling deletes the row and counts what was used, on the reservation's day. A
 * reservation whose call never settled (the process died) is released once its own expiry has passed, by any
 * instance, on the next reservation and by the nightly clean-up, and its whole reservation is counted as used.
 */
@Component
public class AssistantUsage {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(AssistantUsage.class);

    static final String EVERYONE = "all";
    static final Duration MARGIN = Duration.ofMinutes(5);

    private final JdbcTemplate jdbc;
    private final String table;
    private final String budget;
    private final String reservations;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final Duration staleAfter;

    /** A reservation for one model call, kept with the day it was made on, so it is settled on that day. */
    public record Reservation(String id, LocalDate day, long tokens) {
    }

    @Autowired
    public AssistantUsage(JdbcTemplate jdbc, PlatformTransactionManager transactionManager,
                          @Value("${spring.jpa.properties.hibernate.default_schema:}") String schema,
                          @Value("${app.assistant.timeout-seconds:90}") int timeoutSeconds) {
        this(jdbc, transactionManager, schema, timeoutSeconds, Clock.systemUTC());
    }

    AssistantUsage(JdbcTemplate jdbc, PlatformTransactionManager transactionManager, String schema, int timeoutSeconds,
                   Clock clock) {
        this.clock = clock;
        this.jdbc = jdbc;
        String prefix = schema == null || schema.isBlank() ? "" : schema.trim() + ".";
        this.table = prefix + "assistant_usage";
        this.budget = prefix + "assistant_budget";
        this.reservations = prefix + "assistant_reservation";
        this.tx = new TransactionTemplate(transactionManager);
        this.tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.staleAfter = Duration.ofSeconds(Math.max(10, timeoutSeconds)).plus(MARGIN);
    }

    /** Tokens reserved today for model calls still running: the person's, and everyone's. */
    public long reservedToday(long userId) {
        return reserved(Date.valueOf(day()), userId);
    }

    public long reservedTodayByEveryone() {
        return reserved(Date.valueOf(day()), null);
    }

    /**
     * Reserves {@code tokens} for one model call when the person's and everyone's use plus reservations stay
     * within the limits. Returns null, reserving nothing, when they would not.
     */
    public Reservation reserve(long userId, String model, long tokens, long perUser, long total) {
        releaseStale();
        LocalDate today = day();
        return tx.execute(status -> {
            Date day = Date.valueOf(today);
            lock(day, EVERYONE);
            lock(day, person(userId));
            if (used(day, userId) + reserved(day, userId) + tokens > perUser
                    || used(day, null) + reserved(day, null) + tokens > total) {
                return null;
            }
            String id = UUID.randomUUID().toString();
            LocalDateTime now = LocalDateTime.now(clock.withZone(ZoneOffset.UTC));
            jdbc.update("insert into " + reservations + " (id, budget_day, user_id, model, tokens, created_at, expires_at)"
                            + " values (?, ?, ?, ?, ?, ?, ?)", id, day, userId, modelKey(model), tokens,
                    Timestamp.valueOf(now), Timestamp.valueOf(now.plus(staleAfter)));
            return new Reservation(id, today, tokens);
        });
    }

    /**
     * Ends a reservation and counts what the call really used (or the estimate for a call that broke off),
     * both on the day the reservation was made, even when the call ended after midnight.
     */
    public void settle(Reservation reservation, long userId, String model, long input, long output) {
        if (input + output > reservation.tokens()) {
            // Counted in full all the same: once that puts the person or everyone over a budget, no further
            // reservation fits that day
            log.warn("An assistant call used {} tokens, more than the {} reserved for it", input + output, reservation.tokens());
        }
        tx.executeWithoutResult(status -> {
            Date day = Date.valueOf(reservation.day());
            lock(day, EVERYONE);
            lock(day, person(userId));
            if (jdbc.update("delete from " + reservations + " where id = ?", reservation.id()) == 1) {
                add(day, userId, model, 0, input, output, 0);
            } else {
                // Already expired and counted in full by the sweep: add only what went beyond the reservation
                add(day, userId, model, 0, Math.max(0, input + output - reservation.tokens()), 0, 0);
            }
        });
    }

    /** Releases reservations whose own expiry has passed; their calls cannot still be running. */
    public int releaseStale() {
        LocalDateTime now = LocalDateTime.now(clock.withZone(ZoneOffset.UTC));
        record Expired(String id, Date day, long userId, String model, long tokens) {
        }
        List<Expired> expired = jdbc.query("select id, budget_day, user_id, model, tokens from " + reservations
                        + " where expires_at < ?",
                (rs, n) -> new Expired(rs.getString(1), rs.getDate(2), rs.getLong(3), rs.getString(4), rs.getLong(5)),
                Timestamp.valueOf(now));
        int released = 0;
        for (Expired e : expired) {
            // The call may have run to its end: count the whole reservation as used (only once, by whoever deletes it)
            Boolean done = tx.execute(status -> {
                lock(e.day(), EVERYONE);
                lock(e.day(), person(e.userId()));
                if (jdbc.update("delete from " + reservations + " where id = ?", e.id()) == 0) {
                    return false;
                }
                add(e.day(), e.userId(), e.model(), 0, e.tokens(), 0, 0);
                return true;
            });
            released += Boolean.TRUE.equals(done) ? 1 : 0;
        }
        if (released > 0) {
            log.warn("Released {} assistant token reservations left by calls that never finished", released);
        }
        return released;
    }

    private static String modelKey(String model) {
        return model.length() > 120 ? model.substring(0, 120) : model;
    }

    private static String person(long userId) {
        return "user:" + userId;
    }

    // Creates the lock row if needed and locks it; rows are always locked in the same order (everyone, then person)
    private void lock(Date day, String scope) {
        jdbc.update("insert into " + budget + " (budget_day, scope) values (?, ?) on conflict do nothing", day, scope);
        jdbc.queryForList("select scope from " + budget + " where budget_day = ? and scope = ? for update", String.class, day, scope);
    }

    private long reserved(Date day, Long userId) {
        Long reserved = userId == null
                ? jdbc.queryForObject("select coalesce(sum(tokens), 0) from " + reservations + " where budget_day = ?", Long.class, day)
                : jdbc.queryForObject("select coalesce(sum(tokens), 0) from " + reservations + " where budget_day = ? and user_id = ?",
                        Long.class, day, userId);
        return reserved == null ? 0 : reserved;
    }

    public static LocalDate today() {
        return LocalDate.now(ZoneOffset.UTC);
    }

    private LocalDate day() {
        return LocalDate.now(clock.withZone(ZoneOffset.UTC));
    }

    /** Input plus output tokens the person used today, over every model. */
    public long usedToday(long userId) {
        return used(Date.valueOf(day()), userId);
    }

    /** Input plus output tokens everyone used today. */
    public long usedTodayByEveryone() {
        return used(Date.valueOf(day()), null);
    }

    private long used(Date day, Long userId) {
        Long used = userId == null
                ? jdbc.queryForObject("select coalesce(sum(input_tokens + output_tokens), 0) from " + table
                        + " where usage_day = ?", Long.class, day)
                : jdbc.queryForObject("select coalesce(sum(input_tokens + output_tokens), 0) from " + table
                        + " where usage_day = ? and user_id = ?", Long.class, day, userId);
        return used == null ? 0 : used;
    }

    public void countQuestion(long userId, String model) {
        add(userId, model, 1, 0, 0, 0);
    }

    public void countTokens(long userId, String model, long input, long output) {
        add(userId, model, 0, input, output, 0);
    }

    public void countFailure(long userId, String model) {
        add(userId, model, 0, 0, 0, 1);
    }

    private void add(long userId, String model, int questions, long input, long output, int failures) {
        add(Date.valueOf(day()), userId, model, questions, input, output, failures);
    }

    private void add(Date day, long userId, String model, int questions, long input, long output, int failures) {
        String key = model.length() > 120 ? model.substring(0, 120) : model;
        jdbc.update("insert into " + table + " (usage_day, user_id, model, questions, input_tokens, output_tokens, failures)"
                + " values (?, ?, ?, 0, 0, 0, 0) on conflict do nothing", day, userId, key);
        jdbc.update("update " + table + " set questions = questions + ?, input_tokens = input_tokens + ?,"
                        + " output_tokens = output_tokens + ?, failures = failures + ? where usage_day = ? and user_id = ? and model = ?",
                questions, Math.max(0, input), Math.max(0, output), failures, day, userId, key);
    }
}
