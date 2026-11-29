package com.araskos.ecommerce.order;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface OrderRepository extends JpaRepository<Order, Long> {

    @Query("""
            select distinct o from Order o
            join fetch o.customer
            left join fetch o.shippingAddress
            left join fetch o.items i left join fetch i.product
            where o.deletedAt is null and (:status is null or o.status = :status)
            order by o.createdAt desc
            """)
    List<Order> findAllWithDetails(@Param("status") OrderStatus status);

    @Query("""
            select o from Order o
            join fetch o.customer
            left join fetch o.shippingAddress
            left join fetch o.items i left join fetch i.product
            where o.id = :id and o.deletedAt is null
            """)
    Optional<Order> findActiveWithDetails(@Param("id") Long id);

    @Query("select o from Order o where o.deletedAt is null and o.status <> :excluded and o.createdAt >= :since")
    List<Order> findSince(@Param("since") LocalDateTime since, @Param("excluded") OrderStatus excluded);

    long countByDeletedAtIsNull();
}
