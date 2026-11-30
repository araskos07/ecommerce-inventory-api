package com.araskos.ecommerce.throttle;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;

/**
 * Counters in the auth_throttle table, shared by every instance and kept across restarts. Each call runs in
 * its own short transaction, committed at once and independent of the caller's: a counted attempt stays
 * counted even when the sign-in that took it fails later. Times are stored as UTC.
 * <p>
 * Only portable SQL is used (INSERT ... ON CONFLICT DO NOTHING and SELECT ... FOR UPDATE), so the same code
 * runs on PostgreSQL and on the H2 database of the tests.
 */
@Component
public class DatabaseCounterStore implements CounterStore {

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final String table;

    public DatabaseCounterStore(JdbcTemplate jdbc, PlatformTransactionManager transactionManager,
                                @Value("${spring.jpa.properties.hibernate.default_schema:}") String schema) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(transactionManager);
        this.tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.table = schema == null || schema.isBlank() ? "auth_throttle" : schema.trim() + ".auth_throttle";
    }

    private final RowMapper<Counter> counter = (rs, n) ->
            new Counter(rs.getString("throttle_key"), rs.getInt("hits"), instant(rs.getTimestamp("window_start")));

    @Override
    public Taken take(String key, int max, Duration window, Instant now) {
        return tx.execute(status -> {
            Counter old = lockedRow(key, now);
            if (!old.windowStart().plus(window).isAfter(now)) {
                jdbc.update("update " + table + " set hits = 1, window_start = ? where throttle_key = ?", timestamp(now), key);
                return new Taken(true, new Counter(key, 1, now));
            }
            if (old.count() >= max) {
                return new Taken(false, old);
            }
            jdbc.update("update " + table + " set hits = hits + 1 where throttle_key = ?", key);
            return new Taken(true, new Counter(key, old.count() + 1, old.windowStart()));
        });
    }

    /**
     * Creates the row if missing and locks it, so parallel callers for the same key wait here and see each
     * other's counts. A row that already existed is not locked by the insert, so another session can remove it
     * before the lock is taken; then it is created again.
     */
    private Counter lockedRow(String key, Instant now) {
        for (int attempt = 0; attempt < 5; attempt++) {
            jdbc.update("insert into " + table + " (throttle_key, hits, window_start) values (?, 0, ?) on conflict do nothing",
                    key, timestamp(now));
            List<Counter> found = jdbc.query("select throttle_key, hits, window_start from " + table
                    + " where throttle_key = ? for update", counter, key);
            if (!found.isEmpty()) {
                return found.getFirst();
            }
        }
        throw new org.springframework.dao.ConcurrencyFailureException("Counter " + key + " kept disappearing");
    }

    @Override
    public void giveBack(String key) {
        tx.executeWithoutResult(status -> {
            // Locked first, so an attempt taken at the same time is either counted before or waits until after
            List<Counter> found = jdbc.query("select throttle_key, hits, window_start from " + table
                    + " where throttle_key = ? for update", counter, key);
            if (found.isEmpty()) {
                return;
            }
            if (found.getFirst().count() > 1) {
                jdbc.update("update " + table + " set hits = hits - 1 where throttle_key = ?", key);
            } else {
                jdbc.update("delete from " + table + " where throttle_key = ?", key);
            }
        });
    }

    @Override
    public void remove(String key) {
        tx.executeWithoutResult(status -> jdbc.update("delete from " + table + " where throttle_key = ?", key));
    }

    @Override
    public Counter get(String key) {
        List<Counter> found = jdbc.query("select throttle_key, hits, window_start from " + table
                + " where throttle_key = ?", counter, key);
        return found.isEmpty() ? null : found.getFirst();
    }

    @Override
    public int add(String key, int delta, Instant windowStart) {
        return tx.execute(status -> {
            Timestamp start = timestamp(windowStart);
            String update = "update " + table + " set hits = case when window_start < ? then ? else hits + ? end,"
                    + " window_start = case when window_start < ? then ? else window_start end where throttle_key = ?";
            if (jdbc.update(update, start, delta, delta, start, start, key) == 0) {
                if (jdbc.update("insert into " + table + " (throttle_key, hits, window_start) values (?, ?, ?)"
                        + " on conflict do nothing", key, delta, start) == 0) {
                    // Another instance created the row in the meantime
                    jdbc.update(update, start, delta, delta, start, start, key);
                }
            }
            return jdbc.queryForObject("select hits from " + table + " where throttle_key = ?", Integer.class, key);
        });
    }

    @Override
    public List<Counter> findAtLeast(String prefix, int min, Instant since) {
        return jdbc.query("select throttle_key, hits, window_start from " + table
                        + " where throttle_key like ? escape '!' and hits >= ? and window_start > ?",
                counter, likePrefix(prefix), min, timestamp(since));
    }

    @Override
    public int removeOlderThan(Instant before) {
        return tx.execute(status -> jdbc.update("delete from " + table + " where window_start < ?", timestamp(before)));
    }

    private static String likePrefix(String prefix) {
        return prefix.replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
    }

    // Cut to the column's microseconds here, so the database never rounds a window start up into the future
    private static Timestamp timestamp(Instant instant) {
        return Timestamp.valueOf(LocalDateTime.ofInstant(instant.truncatedTo(ChronoUnit.MICROS), ZoneOffset.UTC));
    }

    private static Instant instant(Timestamp timestamp) {
        return timestamp.toLocalDateTime().toInstant(ZoneOffset.UTC);
    }
}
