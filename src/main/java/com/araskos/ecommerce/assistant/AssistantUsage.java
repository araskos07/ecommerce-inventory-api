package com.araskos.ecommerce.assistant;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Date;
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

    static final String EVERYONE = "all";

    private final JdbcTemplate jdbc;
    private final String table;
    private final String budget;
    private final TransactionTemplate tx;

    public AssistantUsage(JdbcTemplate jdbc, PlatformTransactionManager transactionManager,
                          @Value("${spring.jpa.properties.hibernate.default_schema:}") String schema) {
        this.jdbc = jdbc;
        String prefix = schema == null || schema.isBlank() ? "" : schema.trim() + ".";
        this.table = prefix + "assistant_usage";
        this.budget = prefix + "assistant_budget";
        this.tx = new TransactionTemplate(transactionManager);
        this.tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** Tokens reserved today for model calls still running: the person's, and everyone's. */
    public long reservedToday(long userId) {
        return reserved(Date.valueOf(today()), person(userId));
    }

    public long reservedTodayByEveryone() {
        return reserved(Date.valueOf(today()), EVERYONE);
    }

    /**
     * Reserves {@code tokens} for one model call when the person's and everyone's use plus reservations stay
     * within the limits. Returns false, reserving nothing, when they would not.
     */
    public boolean reserve(long userId, long tokens, long perUser, long total) {
        Boolean ok = tx.execute(status -> {
            Date day = Date.valueOf(today());
            long everyone = lock(day, EVERYONE);
            long mine = lock(day, person(userId));
            if (usedToday(userId) + mine + tokens > perUser || usedTodayByEveryone() + everyone + tokens > total) {
                return false;
            }
            shift(day, userId, tokens);
            return true;
        });
        return Boolean.TRUE.equals(ok);
    }

    /** Ends a reservation and counts what the call really used (or the estimate for a call that broke off). */
    public void settle(long userId, String model, long reservedTokens, long input, long output) {
        tx.executeWithoutResult(status -> {
            Date day = Date.valueOf(today());
            lock(day, EVERYONE);
            lock(day, person(userId));
            shift(day, userId, -reservedTokens);
            add(userId, model, 0, input, output, 0);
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

    /** Input plus output tokens the person used today, over every model. */
    public long usedToday(long userId) {
        Long used = jdbc.queryForObject("select coalesce(sum(input_tokens + output_tokens), 0) from " + table
                + " where usage_day = ? and user_id = ?", Long.class, Date.valueOf(today()), userId);
        return used == null ? 0 : used;
    }

    /** Input plus output tokens everyone used today. */
    public long usedTodayByEveryone() {
        Long used = jdbc.queryForObject("select coalesce(sum(input_tokens + output_tokens), 0) from " + table
                + " where usage_day = ?", Long.class, Date.valueOf(today()));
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
        Date day = Date.valueOf(today());
        String key = model.length() > 120 ? model.substring(0, 120) : model;
        jdbc.update("insert into " + table + " (usage_day, user_id, model, questions, input_tokens, output_tokens, failures)"
                + " values (?, ?, ?, 0, 0, 0, 0) on conflict do nothing", day, userId, key);
        jdbc.update("update " + table + " set questions = questions + ?, input_tokens = input_tokens + ?,"
                        + " output_tokens = output_tokens + ?, failures = failures + ? where usage_day = ? and user_id = ? and model = ?",
                questions, Math.max(0, input), Math.max(0, output), failures, day, userId, key);
    }
}
