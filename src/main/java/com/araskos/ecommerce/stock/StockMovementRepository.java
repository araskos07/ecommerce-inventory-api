package com.araskos.ecommerce.stock;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface StockMovementRepository extends JpaRepository<StockMovement, Long> {

    /** Stock changes, newest first, of one product (or all) whose name or SKU matches the search word. */
    @Query(value = """
            select m from StockMovement m join fetch m.product p
            where (:productId is null or p.id = :productId)
              and (:search = '' or p.name ilike concat('%', :search, '%') escape '\\'
                               or p.sku ilike concat('%', :search, '%') escape '\\')
            order by m.createdAt desc, m.id desc
            """,
            countQuery = """
            select count(m) from StockMovement m join m.product p
            where (:productId is null or p.id = :productId)
              and (:search = '' or p.name ilike concat('%', :search, '%') escape '\\'
                               or p.sku ilike concat('%', :search, '%') escape '\\')
            """)
    Page<StockMovement> search(@Param("productId") Long productId, @Param("search") String search, Pageable pageable);

    /** Units one person added or removed by manual adjustment of one product since a moment, up and down added up. */
    @Query("""
            select coalesce(sum(abs(m.quantityChange)), 0) from StockMovement m
            where m.product.id = :productId and m.createdById = :userId
              and m.type = com.araskos.ecommerce.stock.MovementType.ADJUSTMENT and m.createdAt >= :since
            """)
    long adjustedUnits(@Param("productId") Long productId, @Param("userId") Long userId,
                       @Param("since") java.time.LocalDateTime since);
}
