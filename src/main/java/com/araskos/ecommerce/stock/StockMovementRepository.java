package com.araskos.ecommerce.stock;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;

public interface StockMovementRepository extends JpaRepository<StockMovement, Long> {

    @Query("""
            select m from StockMovement m join fetch m.product p
            where (:productId is null or p.id = :productId)
            order by m.createdAt desc, m.id desc
            limit 200
            """)
    List<StockMovement> findLatest(@Param("productId") Long productId);
}
