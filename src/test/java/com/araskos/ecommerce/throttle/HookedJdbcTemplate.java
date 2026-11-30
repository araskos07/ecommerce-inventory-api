package com.araskos.ecommerce.throttle;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import javax.sql.DataSource;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Runs an action once, right after the first statement that matches, to put another session's change at an
 * exact point between two statements of the code under test.
 */
public class HookedJdbcTemplate extends JdbcTemplate {

    private Predicate<String> when = sql -> false;
    private Consumer<String> action = sql -> { };
    private boolean fired;

    public HookedJdbcTemplate(DataSource dataSource) {
        super(dataSource);
    }

    public void afterFirst(Predicate<String> when, Consumer<String> action) {
        this.when = when;
        this.action = action;
        this.fired = false;
    }

    public boolean fired() {
        return fired;
    }

    @Override
    public int update(String sql, Object... args) {
        int result = super.update(sql, args);
        hook(sql);
        return result;
    }

    @Override
    public <T> List<T> query(String sql, RowMapper<T> rowMapper, Object... args) {
        List<T> result = super.query(sql, rowMapper, args);
        hook(sql);
        return result;
    }

    private void hook(String sql) {
        if (!fired && when.test(sql)) {
            fired = true;
            action.accept(sql);
        }
    }
}
