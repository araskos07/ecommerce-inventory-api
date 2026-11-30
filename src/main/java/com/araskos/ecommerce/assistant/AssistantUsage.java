package com.araskos.ecommerce.assistant;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.Date;
import java.time.LocalDate;
import java.time.ZoneOffset;

/**
 * Token use per person, model and day (UTC) in the assistant_usage table: the only thing the assistant
 * stores. Questions and answers are not kept. Each write is a single statement in its own transaction, so
 * counts are shared by every instance; the same portable SQL runs on PostgreSQL and on the test database.
 */
@Component
public class AssistantUsage {

    private final JdbcTemplate jdbc;
    private final String table;

    public AssistantUsage(JdbcTemplate jdbc, @Value("${spring.jpa.properties.hibernate.default_schema:}") String schema) {
        this.jdbc = jdbc;
        this.table = schema == null || schema.isBlank() ? "assistant_usage" : schema.trim() + ".assistant_usage";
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
