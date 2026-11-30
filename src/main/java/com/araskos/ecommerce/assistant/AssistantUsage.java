package com.araskos.ecommerce.assistant;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Date;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;

/**
 * Token use per person, model and day (UTC) in the assistant_usage table: the only thing the assistant
 * stores. Questions and answers are not kept. Each write is a single statement in its own transaction, so
 * counts are shared by every instance; the same portable SQL runs on PostgreSQL and on the test database.
 * <p>
 * Before every model call the worst case it can cost is reserved in assistant_budget (one row for the person
 * and one for everyone, per day), under row locks, so calls running at the same time on any instance cannot
 * together spend more than the budgets allow; afterwards the reservation is swapped for what was used.
 */
@Component
public class AssistantUsage {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(AssistantUsage.class);

    static final String EVERYONE = "all";

    private final JdbcTemplate jdbc;
    private final String table;
    private final String budget;
    private final TransactionTemplate tx;
    private final Clock clock;

    /** A reservation for one model call, kept with the day it was made on, so it is settled on that day. */
    public record Reservation(LocalDate day, long tokens) {
    }

    @Autowired
    public AssistantUsage(JdbcTemplate jdbc, PlatformTransactionManager transactionManager,
                          @Value("${spring.jpa.properties.hibernate.default_schema:}") String schema) {
        this(jdbc, transactionManager, schema, Clock.systemUTC());
    }

    AssistantUsage(JdbcTemplate jdbc, PlatformTransactionManager transactionManager, String schema, Clock clock) {
        this.clock = clock;
        this.jdbc = jdbc;
        String prefix = schema == null || schema.isBlank() ? "" : schema.trim() + ".";
        this.table = prefix + "assistant_usage";
        this.budget = prefix + "assistant_budget";
        this.tx = new TransactionTemplate(transactionManager);
        this.tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** Tokens reserved today for model calls still running: the person's, and everyone's. */
    public long reservedToday(long userId) {
        return reserved(Date.valueOf(day()), person(userId));
    }

    public long reservedTodayByEveryone() {
        return reserved(Date.valueOf(day()), EVERYONE);
    }

    /**
     * Reserves {@code tokens} for one model call when the person's and everyone's use plus reservations stay
     * within the limits. Returns null, reserving nothing, when they would not.
     */
    public Reservation reserve(long userId, long tokens, long perUser, long total) {
        LocalDate today = day();
        return tx.execute(status -> {
            Date day = Date.valueOf(today);
            long everyone = lock(day, EVERYONE);
            long mine = lock(day, person(userId));
            if (used(day, userId) + mine + tokens > perUser || used(day, null) + everyone + tokens > total) {
                return null;
            }
            shift(day, userId, tokens);
            return new Reservation(today, tokens);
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
            shift(day, userId, -reservation.tokens());
            add(day, userId, model, 0, input, output, 0);
        });
    }

    private static String person(long userId) {
        return "user:" + userId;
    }

    // Creates the row if needed and locks it; rows are always locked in the same order (everyone, then person)
    private long lock(Date day, String scope) {
        jdbc.update("insert into " + budget + " (budget_day, scope, reserved_tokens) values (?, ?, 0) on conflict do nothing",
                day, scope);
        Long reserved = jdbc.queryForObject("select reserved_tokens from " + budget + " where budget_day = ? and scope = ? for update",
                Long.class, day, scope);
        return reserved == null ? 0 : reserved;
    }

    private void shift(Date day, long userId, long tokens) {
        jdbc.update("update " + budget + " set reserved_tokens = greatest(reserved_tokens + ?, 0) where budget_day = ? and scope in (?, ?)",
                tokens, day, EVERYONE, person(userId));
    }

    private long reserved(Date day, String scope) {
        Long reserved = jdbc.query("select reserved_tokens from " + budget + " where budget_day = ? and scope = ?",
                rs -> rs.next() ? rs.getLong(1) : 0L, day, scope);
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
