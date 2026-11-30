package com.araskos.ecommerce;

import com.araskos.ecommerce.stock.Stock;
import org.hibernate.Interceptor;
import org.hibernate.type.Type;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Test hook: right after a stock row has been read from the database, another connection takes one unit
 * from it and commits, so the reader now holds an outdated copy. Fires as often as {@link #interferences} says.
 */
public class StockReadInterference implements Interceptor {

    static final AtomicInteger interferences = new AtomicInteger();
    static final AtomicInteger reads = new AtomicInteger();
    static volatile JdbcTemplate jdbc;

    static void reset(JdbcTemplate template) {
        jdbc = template;
        interferences.set(0);
        reads.set(0);
    }

    @Override
    public boolean onLoad(Object entity, Object id, Object[] state, String[] propertyNames, Type[] types) {
        if (entity instanceof Stock) {
            reads.incrementAndGet();
            if (interferences.getAndUpdate(n -> Math.max(0, n - 1)) > 0) {
                CompletableFuture.runAsync(() -> jdbc.update(
                        "update stocks set quantity = quantity - 1, version = version + 1 where id = ?", id)).join();
            }
        }
        return false;
    }
}
