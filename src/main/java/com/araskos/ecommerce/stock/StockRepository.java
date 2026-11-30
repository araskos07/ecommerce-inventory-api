package com.araskos.ecommerce.stock;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface StockRepository extends JpaRepository<Stock, Long> {

    Optional<Stock> findByProductId(Long productId);

    List<Stock> findAllByProductIdIn(Collection<Long> productIds);

    /** One page of the stock of active products, optionally only those at or below their reorder level. */
    @Query(value = """
            select s from Stock s join fetch s.product p left join fetch p.category
            where p.deletedAt is null and (:lowOnly = false or s.quantity <= s.lowStockThreshold)
              and (:search = '' or p.name ilike concat('%', :search, '%') escape '\\'
                               or p.sku ilike concat('%', :search, '%') escape '\\')
            """,
            countQuery = """
            select count(s) from Stock s join s.product p
            where p.deletedAt is null and (:lowOnly = false or s.quantity <= s.lowStockThreshold)
              and (:search = '' or p.name ilike concat('%', :search, '%') escape '\\'
                               or p.sku ilike concat('%', :search, '%') escape '\\')
            """)
    Page<Stock> search(@Param("search") String search, @Param("lowOnly") boolean lowOnly, Pageable pageable);

    /** Like {@link #search}, but the products furthest below their reorder level come first. */
    @Query(value = """
            select s from Stock s join fetch s.product p left join fetch p.category
            where p.deletedAt is null and (:lowOnly = false or s.quantity <= s.lowStockThreshold)
              and (:search = '' or p.name ilike concat('%', :search, '%') escape '\\'
                               or p.sku ilike concat('%', :search, '%') escape '\\')
            order by s.quantity - s.lowStockThreshold, lower(p.name), s.id
            """,
            countQuery = """
            select count(s) from Stock s join s.product p
            where p.deletedAt is null and (:lowOnly = false or s.quantity <= s.lowStockThreshold)
              and (:search = '' or p.name ilike concat('%', :search, '%') escape '\\'
                               or p.sku ilike concat('%', :search, '%') escape '\\')
            """)
    Page<Stock> searchByUrgency(@Param("search") String search, @Param("lowOnly") boolean lowOnly, Pageable pageable);

    /** Products at or below their reorder level, the emptiest first; the page decides how many. */
    @Query("""
            select s from Stock s join fetch s.product p left join fetch p.category
            where p.deletedAt is null and s.quantity <= s.lowStockThreshold
            order by s.quantity asc, s.id asc
            """)
    List<Stock> findLow(Pageable pageable);

    /** Figures over the stock of all active products, in one query. */
    @Query("""
            select count(s) as products, coalesce(sum(s.quantity), 0) as units,
                   sum(case when s.quantity <= s.lowStockThreshold then 1 else 0 end) as low,
                   sum(case when s.quantity <= 0 then 1 else 0 end) as empty,
                   sum(p.currentPrice * s.quantity) as value
            from Stock s join s.product p
            where p.deletedAt is null
            """)
    Totals totals();

    interface Totals {
        Long getProducts();
        Long getUnits();
        Long getLow();
        Long getEmpty();
        java.math.BigDecimal getValue();
    }
}
